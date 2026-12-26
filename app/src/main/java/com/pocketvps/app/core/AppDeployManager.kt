package com.pocketvps.app.core

import android.content.Context
import android.net.Uri
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.model.AppType
import com.pocketvps.app.model.DeployedApp
import com.pocketvps.app.model.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class AppDeployManager(
    private val context: Context,
    private val chroot: ChrootManager,
    private val logs: LogStore,
) {

    suspend fun listApps(): List<DeployedApp> = withContext(Dispatchers.IO) {
        val raw = chroot.readFileText(APPS_JSON_PATH, maxBytes = 256 * 1024).getOrNull().orEmpty().trim()
        val parsed = parseAppsJson(raw)
        if (parsed.isEmpty()) return@withContext emptyList()

        val statusCheck = chroot.execInChroot(
            command = parsed.joinToString("\n") { app ->
                val s = RootShell.shellQuote(app.slug)
                val pidFile = RootShell.shellQuote("/run/pocketvps-${app.slug}.pid")
                when (app.type) {
                    AppType.STATIC, AppType.PHP -> {
                        "if pgrep -x nginx >/dev/null 2>&1; then echo \"RUN_${app.slug}=1\"; else echo \"RUN_${app.slug}=0\"; fi"
                    }
                    AppType.NODE, AppType.PYTHON -> """
                        P=""
                        if command -v pm2 >/dev/null 2>&1; then
                            P=$(pm2 pid "pocketvps-${app.slug}" 2>/dev/null | tr -d '[:space:]')
                            case "${'$'}P" in ''|0|*[!0-9]*) P="";; esac
                        fi
                        if [ -z "${'$'}P" ] && [ -f $pidFile ]; then
                            T=$(cat $pidFile 2>/dev/null | tr -d '[:space:]')
                            if [ -n "${'$'}T" ] && kill -0 "${'$'}T" 2>/dev/null; then P="${'$'}T"; fi
                        fi
                        echo "PID_${app.slug}=${'$'}P"
                        if [ -n "${'$'}P" ]; then echo "RUN_${app.slug}=1"; else echo "RUN_${app.slug}=0"; fi
                    """.trimIndent()
                }
            },
            timeoutSec = 15,
        )
        val statusMap = statusCheck.stdout.lineSequence()
            .mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
            }
            .toMap()

        parsed.map { app ->
            app.copy(
                running = statusMap["RUN_${app.slug}"] == "1",
                pid = statusMap["PID_${app.slug}"]?.toIntOrNull(),
            )
        }
    }

    suspend fun deployFromGit(
        name: String,
        repoUrl: String,
        branch: String,
        type: AppType,
        port: Int,
        installCmd: String = "",
        startCmd: String = "",
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        val slug = slugify(name)
        val cleanUrl = repoUrl.trim()
        val cleanBranch = branch.trim().ifBlank { "main" }
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://") && !cleanUrl.startsWith("git@")) {
            onLine("ERROR: URL Git harus diawali https://, http://, atau git@")
            return@withContext ShellResult(-1, "", "URL Git tidak valid")
        }

        val mountRes = chroot.mount(onLine)
        if (!mountRes.isSuccess) return@withContext mountRes

        val appPath = "$APPS_BASE_DIR/$slug"
        onLine("==> [1/3] Clone repository $cleanUrl (branch: $cleanBranch) ke $appPath...")
        val cloneCmd = """
            set -e
            if ! command -v git >/dev/null 2>&1; then
                echo "ERROR: git belum terpasang! Pasang stack 'Git & Build Essentials' dulu di tab Linux." >&2
                exit 1
            fi
            mkdir -p $APPS_BASE_DIR
            rm -rf ${RootShell.shellQuote(appPath)}
            git clone --depth 1 --branch ${RootShell.shellQuote(cleanBranch)} ${RootShell.shellQuote(cleanUrl)} ${RootShell.shellQuote(appPath)}
            ls -la ${RootShell.shellQuote(appPath)} | head -n 20
        """.trimIndent()
        val cloneRes = chroot.execInChroot(cloneCmd, timeoutSec = 300, onLine = onLine)
        if (!cloneRes.isSuccess) {
            onLine("ERROR: Git clone gagal (exit ${cloneRes.exitCode})")
            return@withContext cloneRes
        }

        val effectiveInstall = installCmd.trim().ifBlank {
            when (type) {
                AppType.NODE -> "[ -f package.json ] && npm install --no-audit --no-fund || true"
                AppType.PYTHON -> "if [ -f requirements.txt ]; then python3 -m pip install -r requirements.txt || python3 -m pip install --break-system-packages -r requirements.txt; fi"
                AppType.PHP -> "if [ -f composer.json ] && command -v composer >/dev/null 2>&1; then composer install --no-interaction --no-dev; fi"
                AppType.STATIC -> ""
            }
        }
        val effectiveStart = startCmd.trim().ifBlank {
            when (type) {
                AppType.NODE -> """if [ -f package.json ] && grep -q '"start"' package.json; then npm start; elif [ -f index.js ]; then node index.js; elif [ -f app.js ]; then node app.js; elif [ -f server.js ]; then node server.js; else node main.js; fi"""
                AppType.PYTHON -> """if [ -f app.py ]; then python3 app.py; elif [ -f main.py ]; then python3 main.py; else python3 bot.py; fi"""
                AppType.STATIC, AppType.PHP -> ""
            }
        }

        if (effectiveInstall.isNotBlank()) {
            onLine("==> [2/3] Menginstal dependensi project...")
            val instRes = chroot.execInChroot(
                "set -e\ncd ${RootShell.shellQuote(appPath)}\n$effectiveInstall",
                timeoutSec = 600,
                onLine = onLine,
            )
            if (!instRes.isSuccess) {
                onLine("WARN: Instalasi dependensi keluar dengan exit ${instRes.exitCode}. Tetap menyimpan app agar bisa diperbaiki/dijalankan ulang.")
            }
        } else {
            onLine("==> [2/3] Tidak ada dependensi tambahan.")
        }

        val app = DeployedApp(
            slug = slug,
            name = name.trim().ifBlank { slug },
            type = type,
            sourceKind = "git",
            repoUrl = cleanUrl,
            branch = cleanBranch,
            port = port.coerceIn(0, 65535),
            installCommand = effectiveInstall,
            startCommand = effectiveStart,
            path = appPath,
        )
        saveOrUpdateApp(app)
        onLine("==> [3/3] Menjalankan ${app.name}...")
        val startRes = startApp(app, onLine)
        if (startRes.isSuccess) {
            logs.ok(TAG, "App '${app.name}' berhasil di-deploy dari Git")
        }
        startRes
    }

    suspend fun deployFromLocalFile(
        name: String,
        uri: Uri,
        fileName: String,
        type: AppType,
        port: Int,
        startCmd: String = "",
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        val slug = slugify(name)
        val mountRes = chroot.mount(onLine)
        if (!mountRes.isSuccess) return@withContext mountRes

        val isZip = fileName.lowercase().endsWith(".zip")
        val tempHost = File(context.cacheDir, "deploy_${slug}_${System.nanoTime()}.${if (isZip) "zip" else "html"}")
        try {
            onLine("==> [1/3] Menyalin file $fileName ke chroot...")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempHost).use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
            } ?: return@withContext ShellResult(-1, "", "Gagal membaca file")

            val chrootTmp = "/tmp/pocketvps_deploy_$slug.${if (isZip) "zip" else "html"}"
            val uploadRes = chroot.writeUploadedBytes(chrootTmp, tempHost)
            if (!uploadRes.isSuccess) {
                onLine("ERROR: Gagal menyalin file ke chroot: ${uploadRes.combined}")
                return@withContext uploadRes
            }

            val appPath = "$APPS_BASE_DIR/$slug"
            onLine("==> [2/3] Menyiapkan direktori $appPath...")
            val prepCmd = if (isZip) {
                """
                    set -e
                    rm -rf ${RootShell.shellQuote(appPath)}
                    mkdir -p ${RootShell.shellQuote(appPath)}
                    if command -v unzip >/dev/null 2>&1; then
                        unzip -oq ${RootShell.shellQuote(chrootTmp)} -d ${RootShell.shellQuote(appPath)}
                    elif command -v python3 >/dev/null 2>&1; then
                        python3 -m zipfile -e ${RootShell.shellQuote(chrootTmp)} ${RootShell.shellQuote(appPath)}
                    else
                        echo "ERROR: unzip tidak ditemukan! Pasang stack 'Nginx Web Server' atau 'Git & Build Essentials' dulu." >&2
                        exit 1
                    fi
                    rm -f ${RootShell.shellQuote(chrootTmp)}
                    # Ratakan jika zip berisi 1 folder pembungkus tunggal (mis. my-web-main/index.html)
                    COUNT=$(ls -A ${RootShell.shellQuote(appPath)} | wc -l | tr -d ' ')
                    ONLY=$(ls -A ${RootShell.shellQuote(appPath)} | head -n1)
                    if [ "${'$'}COUNT" = "1" ] && [ -d ${RootShell.shellQuote(appPath)}/"${'$'}ONLY" ]; then
                        mv ${RootShell.shellQuote(appPath)}/"${'$'}ONLY"/* ${RootShell.shellQuote(appPath)}/ 2>/dev/null || true
                        mv ${RootShell.shellQuote(appPath)}/"${'$'}ONLY"/.[!.]* ${RootShell.shellQuote(appPath)}/ 2>/dev/null || true
                        rmdir ${RootShell.shellQuote(appPath)}/"${'$'}ONLY" 2>/dev/null || true
                    fi
                    ls -la ${RootShell.shellQuote(appPath)} | head -n 20
                """.trimIndent()
            } else {
                """
                    set -e
                    rm -rf ${RootShell.shellQuote(appPath)}
                    mkdir -p ${RootShell.shellQuote(appPath)}
                    mv ${RootShell.shellQuote(chrootTmp)} ${RootShell.shellQuote(appPath)}/index.html
                    chmod 644 ${RootShell.shellQuote(appPath)}/index.html
                    echo "OK: index.html tersimpan di $appPath/index.html"
                """.trimIndent()
            }
            val prepRes = chroot.execInChroot(prepCmd, timeoutSec = 120, onLine = onLine)
            if (!prepRes.isSuccess) return@withContext prepRes

            val effectiveStart = startCmd.trim().ifBlank {
                when (type) {
                    AppType.NODE -> """if [ -f package.json ] && grep -q '"start"' package.json; then npm start; else node index.js; fi"""
                    AppType.PYTHON -> """if [ -f app.py ]; then python3 app.py; else python3 main.py; fi"""
                    else -> ""
                }
            }
            val app = DeployedApp(
                slug = slug,
                name = name.trim().ifBlank { slug },
                type = type,
                sourceKind = "file",
                port = port.coerceIn(0, 65535),
                startCommand = effectiveStart,
                path = appPath,
            )
            saveOrUpdateApp(app)
            onLine("==> [3/3] Menjalankan ${app.name}...")
            startApp(app, onLine)
        } finally {
            tempHost.delete()
        }
    }

    suspend fun deployUploadedArchiveFromPath(
        name: String,
        sourceTemp: File,
        fileName: String,
        type: AppType,
        port: Int,
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        val slug = slugify(name)
        val mountRes = chroot.mount(onLine)
        if (!mountRes.isSuccess) return@withContext mountRes
        val isZip = fileName.lowercase().endsWith(".zip")
        val chrootTmp = "/tmp/pocketvps_web_$slug.${if (isZip) "zip" else "html"}"
        val up = chroot.writeUploadedBytes(chrootTmp, sourceTemp)
        if (!up.isSuccess) return@withContext up
        val appPath = "$APPS_BASE_DIR/$slug"
        val prepCmd = if (isZip) {
            """
                set -e
                rm -rf ${RootShell.shellQuote(appPath)}
                mkdir -p ${RootShell.shellQuote(appPath)}
                unzip -oq ${RootShell.shellQuote(chrootTmp)} -d ${RootShell.shellQuote(appPath)}
                rm -f ${RootShell.shellQuote(chrootTmp)}
                COUNT=$(ls -A ${RootShell.shellQuote(appPath)} | wc -l | tr -d ' ')
                ONLY=$(ls -A ${RootShell.shellQuote(appPath)} | head -n1)
                if [ "${'$'}COUNT" = "1" ] && [ -d ${RootShell.shellQuote(appPath)}/"${'$'}ONLY" ]; then
                    mv ${RootShell.shellQuote(appPath)}/"${'$'}ONLY"/* ${RootShell.shellQuote(appPath)}/ 2>/dev/null || true
                    rmdir ${RootShell.shellQuote(appPath)}/"${'$'}ONLY" 2>/dev/null || true
                fi
            """.trimIndent()
        } else {
            """
                set -e
                rm -rf ${RootShell.shellQuote(appPath)}
                mkdir -p ${RootShell.shellQuote(appPath)}
                mv ${RootShell.shellQuote(chrootTmp)} ${RootShell.shellQuote(appPath)}/index.html
                chmod 644 ${RootShell.shellQuote(appPath)}/index.html
            """.trimIndent()
        }
        val prepRes = chroot.execInChroot(prepCmd, timeoutSec = 120, onLine = onLine)
        if (!prepRes.isSuccess) return@withContext prepRes
        val app = DeployedApp(
            slug = slug,
            name = name.trim().ifBlank { slug },
            type = type,
            sourceKind = "file",
            port = port.coerceIn(0, 65535),
            path = appPath,
        )
        saveOrUpdateApp(app)
        startApp(app, onLine)
    }

    suspend fun createWaBotTemplate(
        name: String,
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        val slug = slugify(name.ifBlank { "bot-wa" })
        val mountRes = chroot.mount(onLine)
        if (!mountRes.isSuccess) return@withContext mountRes
        val appPath = "$APPS_BASE_DIR/$slug"
        onLine("==> Membuat template Starter Bot WA (Baileys, ringan tanpa Chrome) di $appPath...")
        val cmd = """
            set -e
            mkdir -p ${RootShell.shellQuote(appPath)}
            cat > ${RootShell.shellQuote(appPath)}/package.json <<'EOF'
{
  "name": "pocketvps-wa-bot",
  "version": "1.0.0",
  "type": "module",
  "scripts": {
    "start": "node index.js"
  },
  "dependencies": {
    "@whiskeysockets/baileys": "latest",
    "pino": "^9.0.0",
    "qrcode-terminal": "^0.12.0"
  }
}
EOF
            cat > ${RootShell.shellQuote(appPath)}/index.js <<'EOF'
import makeWASocket, { useMultiFileAuthState, DisconnectReason } from '@whiskeysockets/baileys';
import pino from 'pino';
import qrcode from 'qrcode-terminal';

async function startBot() {
  const { state, saveCreds } = await useMultiFileAuthState('./session');
  const sock = makeWASocket({
    auth: state,
    logger: pino({ level: 'silent' }),
  });

  sock.ev.on('creds.update', saveCreds);
  sock.ev.on('connection.update', ({ connection, lastDisconnect, qr }) => {
    if (qr) {
      console.log('Scan QR ini dari WhatsApp -> Perangkat Tertaut:');
      qrcode.generate(qr, { small: true });
    }
    if (connection === 'open') console.log('Bot WA PocketVPS terhubung!');
    if (connection === 'close') {
      const code = lastDisconnect?.error?.output?.statusCode;
      if (code !== DisconnectReason.loggedOut) startBot();
    }
  });

  sock.ev.on('messages.upsert', async ({ messages }) => {
    const msg = messages[0];
    if (!msg?.message || msg.key.fromMe) return;
    const text = msg.message.conversation || msg.message.extendedTextMessage?.text || '';
    if (text.trim().toLowerCase() === '!ping') {
      await sock.sendMessage(msg.key.remoteJid, { text: 'Pong dari PocketVPS Android!' });
    }
  });
}

startBot();
EOF
            echo "OK: Template Bot WA selesai dibuat di $appPath"
            echo "Langkah pairing QR: buka tab Shell (Linux Chroot) -> cd $appPath && npm install && npm start"
        """.trimIndent()
        val res = chroot.execInChroot(cmd, timeoutSec = 60, onLine = onLine)
        if (res.isSuccess) {
            saveOrUpdateApp(
                DeployedApp(
                    slug = slug,
                    name = name.trim().ifBlank { "Bot WA Baileys" },
                    type = AppType.NODE,
                    sourceKind = "template",
                    port = 0,
                    installCommand = "npm install --no-audit --no-fund",
                    startCommand = "npm start",
                    path = appPath,
                ),
            )
            onLine("OK: Template Bot WA tersimpan di daftar Apps. Jalankan npm install + scan QR via tab Shell!")
        }
        res
    }

    suspend fun startApp(app: DeployedApp, onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            val mountRes = chroot.mount(onLine)
            if (!mountRes.isSuccess) return@withContext mountRes
            val qPath = RootShell.shellQuote(app.path)
            val qSlug = RootShell.shellQuote(app.slug)
            val cmd = when (app.type) {
                AppType.STATIC -> {
                    val port = if (app.port in 1024..65535) app.port else 8081
                    """
                        set -e
                        if ! command -v nginx >/dev/null 2>&1; then
                            echo "ERROR: Nginx belum terpasang! Pasang stack 'Nginx Web Server' di tab Linux." >&2
                            exit 1
                        fi
                        DOCROOT=$qPath
                        if [ -f $qPath/dist/index.html ]; then DOCROOT=$qPath/dist;
                        elif [ -f $qPath/public/index.html ]; then DOCROOT=$qPath/public; fi
                        mkdir -p /run/nginx
                        CONF_DIR=/etc/nginx/http.d
                        [ -d /etc/nginx/sites-enabled ] && CONF_DIR=/etc/nginx/sites-enabled
                        mkdir -p "${'$'}CONF_DIR"
                        cat > "${'$'}CONF_DIR/pocketvps-${app.slug}.conf" <<EOF
server {
    listen 0.0.0.0:$port;
    server_name _;
    root ${'$'}DOCROOT;
    index index.html index.htm;
    location / {
        try_files \${'$'}uri \${'$'}uri/ /index.html;
    }
}
EOF
                        nginx -t
                        if pgrep -x nginx >/dev/null 2>&1; then nginx -s reload; else nginx; fi
                        echo "OK: Website '${app.name}' aktif di port $port (root: ${'$'}DOCROOT)"
                    """.trimIndent()
                }
                AppType.PHP -> {
                    val port = if (app.port in 1024..65535) app.port else 8082
                    """
                        set -e
                        if ! command -v nginx >/dev/null 2>&1; then
                            echo "ERROR: Nginx belum terpasang!" >&2; exit 1
                        fi
                        FPM=$(command -v php-fpm83 || command -v php-fpm || true)
                        if [ -z "${'$'}FPM" ]; then
                            echo "ERROR: php-fpm belum terpasang! Pasang stack 'PHP 8.3 + FPM + Composer' dulu." >&2; exit 1
                        fi
                        DOCROOT=$qPath
                        if [ -d $qPath/public ]; then DOCROOT=$qPath/public; fi
                        mkdir -p /run/nginx /run/php
                        pgrep -f php-fpm >/dev/null 2>&1 || "${'$'}FPM" -D || true
                        CONF_DIR=/etc/nginx/http.d
                        [ -d /etc/nginx/sites-enabled ] && CONF_DIR=/etc/nginx/sites-enabled
                        mkdir -p "${'$'}CONF_DIR"
                        cat > "${'$'}CONF_DIR/pocketvps-${app.slug}.conf" <<EOF
server {
    listen 0.0.0.0:$port;
    server_name _;
    root ${'$'}DOCROOT;
    index index.php index.html;
    location / {
        try_files \${'$'}uri \${'$'}uri/ /index.php?\${'$'}query_string;
    }
    location ~ \.php$ {
        fastcgi_pass 127.0.0.1:9000;
        fastcgi_index index.php;
        include fastcgi_params;
        fastcgi_param SCRIPT_FILENAME \${'$'}document_root\${'$'}fastcgi_script_name;
    }
}
EOF
                        nginx -t
                        if pgrep -x nginx >/dev/null 2>&1; then nginx -s reload; else nginx; fi
                        echo "OK: App PHP '${app.name}' aktif di port $port"
                    """.trimIndent()
                }
                AppType.NODE, AppType.PYTHON -> {
                    val runCmd = app.startCommand.ifBlank {
                        if (app.type == AppType.NODE) "node index.js" else "python3 app.py"
                    }
                    val logFile = "/var/log/pocketvps-${app.slug}.log"
                    val pidFile = "/run/pocketvps-${app.slug}.pid"
                    """
                        set -e
                        mkdir -p /var/log /run
                        cd $qPath
                        if command -v pm2 >/dev/null 2>&1; then
                            pm2 delete "pocketvps-${app.slug}" >/dev/null 2>&1 || true
                            pm2 start /bin/sh --name "pocketvps-${app.slug}" --cwd $qPath -- -c ${RootShell.shellQuote(runCmd)}
                            pm2 save >/dev/null 2>&1 || true
                            echo "OK: App '${app.name}' berjalan via PM2!"
                        else
                            if [ -f $pidFile ]; then kill $(cat $pidFile) 2>/dev/null || true; fi
                            nohup /bin/sh -c ${RootShell.shellQuote(runCmd)} > $logFile 2>&1 < /dev/null &
                            echo $! > $pidFile
                            sleep 1
                            if kill -0 $(cat $pidFile) 2>/dev/null; then
                                echo "OK: App '${app.name}' berjalan (PID $(cat $pidFile)). Log: $logFile"
                            else
                                echo "ERROR: App langsung berhenti. Isi log:" >&2
                                tail -n 30 $logFile >&2 || true
                                exit 1
                            fi
                        fi
                    """.trimIndent()
                }
            }
            val res = chroot.execInChroot(cmd, timeoutSec = 60, onLine = onLine)
            if (res.isSuccess) logs.ok(TAG, "Started app $qSlug")
            res
        }

    suspend fun stopApp(app: DeployedApp, onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            val cmd = when (app.type) {
                AppType.STATIC, AppType.PHP -> """
                    rm -f /etc/nginx/http.d/pocketvps-${app.slug}.conf /etc/nginx/sites-enabled/pocketvps-${app.slug}.conf
                    if pgrep -x nginx >/dev/null 2>&1; then nginx -s reload 2>/dev/null || true; fi
                    echo "OK: Konfigurasi Nginx '${app.name}' dinonaktifkan"
                """.trimIndent()
                AppType.NODE, AppType.PYTHON -> """
                    if command -v pm2 >/dev/null 2>&1; then
                        pm2 stop "pocketvps-${app.slug}" 2>/dev/null || true
                    fi
                    if [ -f /run/pocketvps-${app.slug}.pid ]; then
                        kill $(cat /run/pocketvps-${app.slug}.pid) 2>/dev/null || true
                        rm -f /run/pocketvps-${app.slug}.pid
                    fi
                    echo "OK: App '${app.name}' dihentikan"
                """.trimIndent()
            }
            chroot.execInChroot(cmd, timeoutSec = 30, onLine = onLine)
        }

    suspend fun pullAndRestart(app: DeployedApp, onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            if (app.sourceKind != "git") {
                onLine("WARN: App ini bukan berasal dari Git, hanya me-restart.")
                stopApp(app, onLine)
                return@withContext startApp(app, onLine)
            }
            onLine("==> Menjalankan git pull pada ${app.name}...")
            val qPath = RootShell.shellQuote(app.path)
            val instPart = if (app.installCommand.isNotBlank()) app.installCommand else "true"
            val res = chroot.execInChroot(
                """
                    set -e
                    cd $qPath
                    git pull origin ${RootShell.shellQuote(app.branch)}
                    $instPart
                    echo "OK: Update selesai!"
                """.trimIndent(),
                timeoutSec = 300,
                onLine = onLine,
            )
            if (!res.isSuccess) return@withContext res
            stopApp(app, onLine)
            startApp(app, onLine)
        }

    suspend fun readAppLogs(app: DeployedApp): String = withContext(Dispatchers.IO) {
        val cmd = if (app.type == AppType.STATIC || app.type == AppType.PHP) {
            "tail -n 80 /var/log/nginx/error.log /var/log/nginx/access.log 2>/dev/null || echo '(belum ada log nginx)'"
        } else {
            """
                if command -v pm2 >/dev/null 2>&1 && pm2 describe "pocketvps-${app.slug}" >/dev/null 2>&1; then
                    pm2 logs "pocketvps-${app.slug}" --nostream --lines 100 2>&1
                elif [ -f /var/log/pocketvps-${app.slug}.log ]; then
                    tail -n 120 /var/log/pocketvps-${app.slug}.log
                else
                    echo "(belum ada log untuk ${app.name})"
                fi
            """.trimIndent()
        }
        val res = chroot.execInChroot(cmd, timeoutSec = 20)
        res.combined.ifBlank { "(tidak ada log)" }
    }

    suspend fun deleteApp(app: DeployedApp, onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            stopApp(app, onLine)
            val res = chroot.execInChroot(
                """
                    if command -v pm2 >/dev/null 2>&1; then
                        pm2 delete "pocketvps-${app.slug}" >/dev/null 2>&1 || true
                        pm2 save >/dev/null 2>&1 || true
                    fi
                    rm -rf ${RootShell.shellQuote(app.path)} /var/log/pocketvps-${app.slug}.log /run/pocketvps-${app.slug}.pid
                    echo "OK: App '${app.name}' dihapus"
                """.trimIndent(),
                timeoutSec = 30,
                onLine = onLine,
            )
            val remaining = listApps().filterNot { it.slug == app.slug }
            writeAppsJson(remaining)
            res
        }

    suspend fun updateAppConfig(
        slug: String,
        autoRestart: Boolean? = null,
        startOrder: Int? = null,
        manuallyStopped: Boolean? = null,
    ): DeployedApp? = withContext(Dispatchers.IO) {
        val current = runCatching {
            parseAppsJson(chroot.readFileText(APPS_JSON_PATH).getOrNull().orEmpty())
        }.getOrDefault(emptyList())
        val existing = current.find { it.slug == slug } ?: return@withContext null
        val updated = existing.copy(
            autoRestart = autoRestart ?: existing.autoRestart,
            startOrder = (startOrder ?: existing.startOrder).coerceIn(1, 99),
            manuallyStopped = manuallyStopped ?: existing.manuallyStopped,
        )
        writeAppsJson(current.filterNot { it.slug == slug } + updated)
        updated
    }

    private suspend fun saveOrUpdateApp(app: DeployedApp) {
        val current = runCatching {
            parseAppsJson(chroot.readFileText(APPS_JSON_PATH).getOrNull().orEmpty())
        }.getOrDefault(emptyList())
        val existing = current.find { it.slug == app.slug }
        val merged = if (existing != null) {
            app.copy(
                autoRestart = app.autoRestart || existing.autoRestart,
                startOrder = existing.startOrder,
                manuallyStopped = false,
            )
        } else app
        val updated = current.filterNot { it.slug == merged.slug } + merged
        writeAppsJson(updated)
    }

    private suspend fun writeAppsJson(apps: List<DeployedApp>) {
        val arr = JSONArray()
        apps.forEach { a ->
            arr.put(JSONObject().apply {
                put("slug", a.slug)
                put("name", a.name)
                put("type", a.type.id)
                put("sourceKind", a.sourceKind)
                put("repoUrl", a.repoUrl)
                put("branch", a.branch)
                put("port", a.port)
                put("installCommand", a.installCommand)
                put("startCommand", a.startCommand)
                put("path", a.path)
                put("autoRestart", a.autoRestart)
                put("startOrder", a.startOrder)
                put("manuallyStopped", a.manuallyStopped)
                put("createdAt", a.createdAt)
            })
        }
        chroot.writeFileText(APPS_JSON_PATH, arr.toString(2))
    }

    companion object {
        const val TAG = "Deploy"
        const val APPS_BASE_DIR = "/var/www/apps"
        const val APPS_JSON_PATH = "/etc/pocketvps/apps.json"

        fun slugify(raw: String): String {
            val cleaned = raw.lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(32)
            return cleaned.ifBlank { "app-${System.currentTimeMillis() % 10000}" }
        }

        fun parseAppsJson(raw: String): List<DeployedApp> {
            if (raw.isBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val slug = o.optString("slug").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val typeId = o.optString("type", "static")
                    val type = AppType.entries.find { it.id == typeId } ?: AppType.STATIC
                    DeployedApp(
                        slug = slug,
                        name = o.optString("name", slug),
                        type = type,
                        sourceKind = o.optString("sourceKind", "file"),
                        repoUrl = o.optString("repoUrl", ""),
                        branch = o.optString("branch", "main"),
                        port = o.optInt("port", 0),
                        installCommand = o.optString("installCommand", ""),
                        startCommand = o.optString("startCommand", ""),
                        path = o.optString("path", "$APPS_BASE_DIR/$slug"),
                        autoRestart = o.optBoolean("autoRestart", false),
                        startOrder = o.optInt("startOrder", 10).coerceIn(1, 99),
                        manuallyStopped = o.optBoolean("manuallyStopped", false),
                        createdAt = o.optLong("createdAt", 0L),
                    )
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
