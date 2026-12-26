package com.pocketvps.app.server

import android.content.Context
import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.core.RootShell
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.TerminalMode
import com.pocketvps.app.service.VpsController
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class AdminHttpServer(
    private val context: Context,
    private val prefs: VpsPrefs,
    private val logs: LogStore,
    private val controller: VpsController,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val workers = Executors.newFixedThreadPool(16)
    private val sessions = ConcurrentHashMap<String, SessionInfo>()
    private val loginFailures = ConcurrentHashMap<String, FailureBucket>()
    private val random = SecureRandom()

    val isRunning: Boolean get() = running.get()

    fun start(port: Int, bindAll: Boolean): Boolean {
        if (running.get()) stop()
        return try {
            val backlog = 50
            val bindAddr = if (bindAll) InetAddress.getByName("0.0.0.0") else InetAddress.getByName("127.0.0.1")
            val ss = ServerSocket(port, backlog, bindAddr)
            serverSocket = ss
            running.set(true)
            acceptThread = Thread {
                while (running.get()) {
                    try {
                        val socket = ss.accept()
                        socket.soTimeout = 30_000
                        workers.execute { handleSocket(socket) }
                    } catch (e: IOException) {
                        if (running.get()) {
                            logs.warn(TAG, "Socket accept error: ${e.message}")
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "PocketVPS-HttpAccept"
                start()
            }
            logs.ok(TAG, "Web Admin Panel aktif di ${if (bindAll) "0.0.0.0" else "127.0.0.1"}:$port")
            true
        } catch (e: Exception) {
            logs.error(TAG, "Gagal menyalakan Web Panel di port $port: ${e.message}")
            running.set(false)
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        sessions.clear()
        logs.info(TAG, "Web Admin Panel dihentikan")
    }

    private fun handleSocket(socket: Socket) {
        socket.use { s ->
            val clientIp = s.inetAddress?.hostAddress ?: "unknown"
            try {
                val input = BufferedInputStream(s.getInputStream())
                val output = s.getOutputStream()

                val requestLine = readAsciiLine(input) ?: return
                val reqParts = requestLine.split(' ')
                if (reqParts.size < 2) return
                val method = reqParts[0].uppercase()
                val rawTarget = reqParts[1]

                val headers = mutableMapOf<String, String>()
                var headerBytes = 0
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    headerBytes += line.length
                    if (headerBytes > MAX_HEADER_BYTES) {
                        sendJson(output, 431, "Header Too Large", JSONObject().put("error", "Header terlalu besar"))
                        return
                    }
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                    }
                }

                val pathOnly = rawTarget.substringBefore('?')
                val query = parseQuery(rawTarget.substringAfter('?', ""))
                val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

                route(method, pathOnly, query, headers, input, contentLength, output, clientIp)
            } catch (_: Exception) {
            }
        }
    }

    private fun route(
        method: String,
        path: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        bodyStream: InputStream,
        contentLength: Long,
        output: OutputStream,
        clientIp: String,
    ) {
        if (method == "OPTIONS") {
            sendBytes(output, 204, "No Content", "text/plain", ByteArray(0))
            return
        }

        // Public health check
        if (path == "/api/health" && method == "GET") {
            sendJson(output, 200, "OK", JSONObject().put("ok", true).put("app", "PocketVPS"))
            return
        }

        // Login / Logout
        if (path == "/api/login" && method == "POST") {
            handleLogin(bodyStream, contentLength, output, clientIp)
            return
        }
        if (path == "/api/logout" && method == "POST") {
            val tok = extractToken(headers)
            if (tok != null) sessions.remove(tok)
            sendJson(
                output,
                200,
                "OK",
                JSONObject().put("ok", true),
                extraHeaders = mapOf("Set-Cookie" to "pvps_session=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0"),
            )
            return
        }

        // Static Web Panel assets
        if (!path.startsWith("/api/")) {
            serveStaticAsset(path, output)
            return
        }

        // Protected API check (supports Admin/Viewer session cookies and Bearer API token)
        val role = resolveAuthRole(headers)
        if (role == null) {
            sendJson(output, 401, "Unauthorized", JSONObject().put("error", "Sesi atau API token tidak valid. Silakan login kembali."))
            return
        }
        if (role == ROLE_VIEWER && !isViewerAllowed(method, path)) {
            sendJson(output, 403, "Forbidden", JSONObject().put("error", "Akun Viewer hanya memiliki akses baca (read-only)."))
            return
        }

        when {
            path == "/api/status" && method == "GET" -> {
                val payload = JsonCodec.stateToJson(controller.state.value).put("authRole", role)
                sendJson(output, 200, "OK", payload)
            }

            path == "/api/logs" && method == "GET" -> {
                sendJson(output, 200, "OK", JSONObject().put("logs", JsonCodec.logsToJson(logs.logs.value)))
            }

            path == "/api/logs/clear" && method == "POST" -> {
                logs.clear()
                sendJson(output, 200, "OK", JSONObject().put("ok", true))
            }

            path == "/api/terminal" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val cmd = json.optString("command", "").trim()
                val modeStr = json.optString("mode", "chroot")
                if (cmd.isEmpty()) {
                    sendJson(output, 400, "Bad Request", JSONObject().put("error", "Command kosong"))
                    return
                }
                val mode = if (modeStr == "android") TerminalMode.ANDROID_ROOT else TerminalMode.CHROOT
                val res = runBlocking { controller.executeCommandDirect(mode, cmd) }
                sendJson(
                    output,
                    200,
                    "OK",
                    JSONObject()
                        .put("exitCode", res.exitCode)
                        .put("output", res.combined.ifBlank { "(tidak ada output)" }),
                )
            }

            path == "/api/service" && method == "POST" -> {
                handleServiceAction(readJsonBody(bodyStream, contentLength), output)
            }

            path == "/api/apps/deploy-git" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val name = json.optString("name", "").trim()
                val repoUrl = json.optString("repoUrl", "").trim()
                val branch = json.optString("branch", "main").trim()
                val typeStr = json.optString("type", "static")
                val port = json.optInt("port", 8081)
                val installCmd = json.optString("installCmd", "")
                val startCmd = json.optString("startCmd", "")
                if (name.isEmpty() || repoUrl.isEmpty()) {
                    sendJson(output, 400, "Bad Request", JSONObject().put("error", "Nama dan URL Git wajib diisi"))
                    return
                }
                val type = com.pocketvps.app.model.AppType.entries.find { it.id == typeStr } ?: com.pocketvps.app.model.AppType.STATIC
                controller.deployAppFromGit(name, repoUrl, branch, type, port, installCmd, startCmd)
                sendJson(output, 200, "OK", JSONObject().put("ok", true).put("message", "Deploy '$name' dimulai. Pantau Terminal Installer."))
            }

            path == "/api/apps/deploy-file" && (method == "PUT" || method == "POST") -> {
                val name = query["name"].orEmpty().trim()
                val fileName = query["fileName"].orEmpty().ifBlank { "site.zip" }
                val typeStr = query["type"].orEmpty().ifBlank { "static" }
                val port = query["port"]?.toIntOrNull() ?: 8081
                if (name.isEmpty()) {
                    sendJson(output, 400, "Bad Request", JSONObject().put("error", "Parameter name wajib"))
                    return
                }
                if (contentLength > MAX_UPLOAD_BYTES) {
                    sendJson(output, 413, "Payload Too Large", JSONObject().put("error", "Maksimal ukuran upload 100 MB"))
                    return
                }
                val tempFile = File(context.cacheDir, "app_up_${System.nanoTime()}.bin")
                try {
                    FileOutputStream(tempFile).use { fos -> copyExact(bodyStream, fos, contentLength) }
                    val type = com.pocketvps.app.model.AppType.entries.find { it.id == typeStr } ?: com.pocketvps.app.model.AppType.STATIC
                    val res = runBlocking { controller.deployer.deployUploadedArchiveFromPath(name, tempFile, fileName, type, port) }
                    controller.refreshAllAsync()
                    sendJson(output, if (res.isSuccess) 200 else 500, if (res.isSuccess) "OK" else "Error", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
                } finally {
                    tempFile.delete()
                }
            }

            path == "/api/apps/template-wabot" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val name = json.optString("name", "Bot WA Baileys").trim()
                controller.createWaBotTemplate(name)
                sendJson(output, 200, "OK", JSONObject().put("ok", true).put("message", "Starter Bot WA sedang dibuat. Pantau Terminal Installer."))
            }

            path == "/api/apps/action" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val slug = json.optString("slug", "")
                val action = json.optString("action", "")
                val app = controller.state.value.deployedApps.find { it.slug == slug }
                if (app == null) {
                    sendJson(output, 404, "Not Found", JSONObject().put("error", "App tidak ditemukan: $slug"))
                    return
                }
                when (action) {
                    "start" -> controller.startDeployedApp(app)
                    "stop" -> controller.stopDeployedApp(app)
                    "pull" -> controller.pullAndRestartDeployedApp(app)
                    "logs" -> controller.showDeployedAppLogs(app)
                    "delete" -> controller.deleteDeployedApp(app)
                    else -> {
                        sendJson(output, 400, "Bad Request", JSONObject().put("error", "Aksi tidak dikenal: $action"))
                        return
                    }
                }
                sendJson(output, 200, "OK", JSONObject().put("ok", true).put("message", "Aksi '$action' dijalankan untuk ${app.name}."))
            }

            path == "/api/files" && method == "GET" -> {
                val targetPath = query["path"].orEmpty().ifBlank { "/root" }
                val files = runBlocking { controller.chroot.listFiles(targetPath) }
                sendJson(
                    output,
                    200,
                    "OK",
                    JSONObject()
                        .put("path", RootShell.normalizeChrootPath(targetPath))
                        .put("files", JsonCodec.fileListToJson(files)),
                )
            }

            path == "/api/files/read" && method == "GET" -> {
                val targetPath = query["path"].orEmpty()
                if (targetPath.isBlank()) {
                    sendJson(output, 400, "Bad Request", JSONObject().put("error", "Parameter path wajib"))
                    return
                }
                val result = runBlocking { controller.chroot.readFileText(targetPath) }
                if (result.isSuccess) {
                    sendJson(
                        output,
                        200,
                        "OK",
                        JSONObject()
                            .put("path", RootShell.normalizeChrootPath(targetPath))
                            .put("content", result.getOrNull().orEmpty()),
                    )
                } else {
                    sendJson(output, 404, "Not Found", JSONObject().put("error", result.exceptionOrNull()?.message ?: "Gagal membaca file"))
                }
            }

            path == "/api/files/write" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val targetPath = json.optString("path", "")
                val content = json.optString("content", "")
                if (targetPath.isBlank()) {
                    sendJson(output, 400, "Bad Request", JSONObject().put("error", "Parameter path wajib"))
                    return
                }
                val res = runBlocking { controller.chroot.writeFileText(targetPath, content) }
                sendJson(output, if (res.isSuccess) 200 else 500, if (res.isSuccess) "OK" else "Error", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
            }

            path == "/api/files/upload" && (method == "PUT" || method == "POST") -> {
                handleFileUpload(query["path"].orEmpty(), bodyStream, contentLength, output)
            }

            path == "/api/files/download" && method == "GET" -> {
                handleFileDownload(query["path"].orEmpty(), output)
            }

            path == "/api/files/mkdir" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val targetPath = json.optString("path", "")
                val res = runBlocking { controller.chroot.mkdir(targetPath) }
                sendJson(output, if (res.isSuccess) 200 else 500, "OK", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
            }

            path == "/api/files" && method == "DELETE" -> {
                val targetPath = query["path"].orEmpty()
                val res = runBlocking { controller.chroot.deletePath(targetPath) }
                sendJson(output, if (res.isSuccess) 200 else 400, "OK", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
            }

            path == "/api/files/rename" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val oldPath = json.optString("oldPath", "")
                val newPath = json.optString("newPath", "")
                if (oldPath.isBlank() || newPath.isBlank()) {
                    sendJson(output, 400, "Bad Request", JSONObject().put("error", "oldPath dan newPath wajib"))
                    return
                }
                val res = runBlocking { controller.chroot.renamePath(oldPath, newPath) }
                sendJson(output, if (res.isSuccess) 200 else 400, "OK", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
            }

            path == "/api/files/chmod" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val targetPath = json.optString("path", "")
                val mode = json.optString("mode", "")
                val res = runBlocking { controller.chroot.chmodPath(targetPath, mode) }
                sendJson(output, if (res.isSuccess) 200 else 400, "OK", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
            }

            path == "/api/files/zip" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val targetPath = json.optString("path", "")
                val res = runBlocking { controller.chroot.createZip(targetPath) }
                sendJson(output, if (res.isSuccess) 200 else 500, "OK", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
            }

            path == "/api/files/extract" && method == "POST" -> {
                val json = readJsonBody(bodyStream, contentLength)
                val targetPath = json.optString("path", "")
                val res = runBlocking { controller.chroot.extractArchive(targetPath) }
                sendJson(output, if (res.isSuccess) 200 else 500, "OK", JSONObject().put("ok", res.isSuccess).put("message", res.combined))
            }

            path == "/api/files/search" && method == "GET" -> {
                val base = query["path"].orEmpty().ifBlank { "/root" }
                val q = query["q"].orEmpty()
                val files = runBlocking { controller.chroot.searchFiles(base, q) }
                sendJson(
                    output,
                    200,
                    "OK",
                    JSONObject()
                        .put("path", RootShell.normalizeChrootPath(base))
                        .put("files", JsonCodec.fileListToJson(files)),
                )
            }

            path == "/api/toolbox/status" && method == "GET" -> {
                val (cronRunning, jobs) = if (controller.state.value.rootfs.installed) {
                    runBlocking { controller.toolbox.listCronJobs() }
                } else (false to emptyList())
                val ports = runBlocking { controller.toolbox.listListeningPorts() }
                val procs = if (controller.state.value.rootfs.installed) {
                    runBlocking { controller.toolbox.listChrootProcesses() }
                } else emptyList()
                val tz = if (controller.state.value.rootfs.installed) {
                    runBlocking { controller.toolbox.readCurrentTimezone() }
                } else "UTC"
                val startup = if (controller.state.value.rootfs.installed) {
                    runBlocking { controller.toolbox.readStartupScript() }
                } else ""
                val body = JSONObject().apply {
                    put("crondRunning", cronRunning)
                    put("timezone", tz)
                    put("startupScript", startup)
                    put("cronJobs", org.json.JSONArray().apply {
                        jobs.forEach { j ->
                            put(JSONObject().put("schedule", j.schedule).put("command", j.command).put("raw", j.raw))
                        }
                    })
                    put("ports", org.json.JSONArray().apply {
                        ports.forEach { p ->
                            put(JSONObject().put("proto", p.proto).put("address", p.address).put("port", p.port).put("process", p.process))
                        }
                    })
                    put("processes", org.json.JSONArray().apply {
                        procs.forEach { p ->
                            put(JSONObject().put("pid", p.pid).put("user", p.user).put("cpu", p.cpu).put("mem", p.mem).put("command", p.command))
                        }
                    })
                }
                sendJson(output, 200, "OK", body)
            }

            path == "/api/toolbox/action" && method == "POST" -> {
                handleToolboxAction(readJsonBody(bodyStream, contentLength), output)
            }

            else -> {
                sendJson(output, 404, "Not Found", JSONObject().put("error", "Endpoint tidak ditemukan: $path"))
            }
        }
    }

    private fun handleToolboxAction(json: JSONObject, output: OutputStream) {
        val action = json.optString("action", "")
        var ok = true
        val msg: String
        when (action) {
            "add_cron" -> {
                val r = runBlocking { controller.toolbox.addCronJob(json.optString("schedule", ""), json.optString("command", "")) }
                ok = r.isSuccess; msg = r.combined
            }
            "delete_cron" -> {
                val r = runBlocking { controller.toolbox.deleteCronJob(json.optString("raw", "")) }
                ok = r.isSuccess; msg = r.combined
            }
            "toggle_crond" -> {
                val r = runBlocking { controller.toolbox.toggleCrond(json.optBoolean("enable", true)) }
                ok = r.isSuccess; msg = r.combined
            }
            "kill_pid" -> {
                val pid = json.optInt("pid", -1)
                val force = json.optBoolean("force", false)
                val r = runBlocking { controller.toolbox.killProcess(pid, force) }
                ok = r.isSuccess; msg = r.combined
            }
            "set_timezone" -> {
                controller.setTimezoneAsync(json.optString("timezone", "Asia/Jakarta"))
                msg = "Mengatur timezone di background. Pantau Terminal Installer."
            }
            "save_startup" -> {
                val r = runBlocking { controller.toolbox.saveStartupScript(json.optString("content", "")) }
                ok = r.isSuccess; msg = r.combined.ifBlank { if (ok) "services.sh tersimpan (+x)" else "Gagal simpan" }
            }
            "clean_cache" -> {
                controller.cleanCachesAsync()
                msg = "Pembersihan cache dimulai. Pantau Terminal Installer."
            }
            "netdiag" -> {
                controller.runNetworkDiagAsync()
                msg = "Diagnostik jaringan berjalan. Pantau Terminal Installer."
            }
            "backup" -> {
                controller.backupVpsAsync()
                msg = "Backup dimulai ke /sdcard/PocketVPS-Backup."
            }
            else -> {
                sendJson(output, 400, "Bad Request", JSONObject().put("error", "Aksi toolbox tidak dikenal: $action"))
                return
            }
        }
        sendJson(output, if (ok) 200 else 500, if (ok) "OK" else "Error", JSONObject().put("ok", ok).put("message", msg))
    }

    private fun handleLogin(
        bodyStream: InputStream,
        contentLength: Long,
        output: OutputStream,
        clientIp: String,
    ) {
        val now = System.currentTimeMillis()
        val bucket = loginFailures[clientIp]
        if (bucket != null && bucket.blockedUntil > now) {
            val waitSec = ((bucket.blockedUntil - now) / 1000L).coerceAtLeast(1L)
            sendJson(output, 429, "Too Many Requests", JSONObject().put("error", "Terlalu banyak percobaan. Coba lagi dalam ${waitSec}s."))
            return
        }

        val json = readJsonBody(bodyStream, contentLength)
        val submitted = json.optString("password", "")
        val role = when {
            constantTimeEquals(submitted, prefs.adminPassword) -> ROLE_ADMIN
            prefs.viewerPassword.isNotBlank() && constantTimeEquals(submitted, prefs.viewerPassword) -> ROLE_VIEWER
            else -> null
        }
        if (role == null) {
            val current = loginFailures.getOrPut(clientIp) { FailureBucket() }
            current.count++
            if (current.count >= MAX_LOGIN_FAILURES) {
                current.blockedUntil = now + LOCKOUT_MS
                current.count = 0
            }
            logs.warn(TAG, "Login Web Panel gagal dari $clientIp")
            sendJson(output, 401, "Unauthorized", JSONObject().put("error", "Password salah."))
            return
        }

        loginFailures.remove(clientIp)
        val token = generateSessionToken()
        sessions[token] = SessionInfo(role = role, expiresAt = now + SESSION_TTL_MS)
        logs.info(TAG, "Login Web Panel berhasil ($role) dari $clientIp")
        sendJson(
            output,
            200,
            "OK",
            JSONObject().put("ok", true).put("token", token).put("role", role),
            extraHeaders = mapOf(
                "Set-Cookie" to "pvps_session=$token; HttpOnly; SameSite=Strict; Path=/; Max-Age=${SESSION_TTL_MS / 1000L}",
            ),
        )
    }

    private fun handleServiceAction(json: JSONObject, output: OutputStream) {
        val action = json.optString("action", "")
        val resultMsg: String
        var ok = true
        when (action) {
            "mount" -> {
                val r = runBlocking { controller.chroot.mount() }
                ok = r.isSuccess; resultMsg = r.combined.ifBlank { if (ok) "Chroot di-mount" else "Gagal mount" }
            }
            "unmount" -> {
                val r = runBlocking { controller.chroot.unmount() }
                ok = r.isSuccess; resultMsg = r.combined.ifBlank { "Chroot di-unmount" }
            }
            "start_ssh" -> {
                val r = runBlocking { controller.chroot.startSshd() }
                ok = r.isSuccess; resultMsg = r.combined
            }
            "stop_ssh" -> {
                val r = runBlocking { controller.chroot.stopSshd() }
                ok = r.isSuccess; resultMsg = r.combined
            }
            "restart_ssh" -> {
                runBlocking { controller.chroot.stopSshd() }
                val r = runBlocking { controller.chroot.startSshd() }
                ok = r.isSuccess; resultMsg = r.combined
            }
            "install_stack" -> {
                val stackId = json.optString("stackId", "")
                val stack = ChrootManager.PACKAGE_STACKS.find { it.id == stackId }
                if (stack == null) {
                    sendJson(output, 400, "Bad Request", JSONObject().put("error", "Stack tidak dikenal: $stackId"))
                    return
                }
                controller.installStackAsync(stack)
                resultMsg = "Memasang ${stack.title} di background. Pantau tab Logs."
            }
            "install_cloudflared" -> {
                controller.installCloudflaredAsync()
                resultMsg = "Memasang cloudflared di background. Pantau tab Logs."
            }
            "start_quick_tunnel" -> {
                val target = json.optString("targetUrl", "http://127.0.0.1:${prefs.webPort}")
                controller.tunnel.startQuickTunnel(target)
                resultMsg = "Quick Tunnel dimulai menuju $target"
            }
            "start_named_tunnel" -> {
                val token = json.optString("token", prefs.cloudflareToken)
                controller.tunnel.startNamedTunnel(token)
                resultMsg = "Named Tunnel dimulai"
            }
            "stop_tunnel" -> {
                controller.tunnel.stopTunnel()
                resultMsg = "Tunnel dihentikan"
            }
            "refresh" -> {
                controller.refreshAllAsync()
                resultMsg = "Status diperbarui"
            }
            else -> {
                sendJson(output, 400, "Bad Request", JSONObject().put("error", "Aksi tidak dikenal: $action"))
                return
            }
        }
        controller.refreshAllAsync()
        sendJson(output, if (ok) 200 else 500, if (ok) "OK" else "Error", JSONObject().put("ok", ok).put("message", resultMsg))
    }

    private fun handleFileUpload(
        rawPath: String,
        bodyStream: InputStream,
        contentLength: Long,
        output: OutputStream,
    ) {
        if (rawPath.isBlank()) {
            sendJson(output, 400, "Bad Request", JSONObject().put("error", "Parameter path wajib"))
            return
        }
        if (contentLength > MAX_UPLOAD_BYTES) {
            sendJson(output, 413, "Payload Too Large", JSONObject().put("error", "Maksimal ukuran upload 100 MB"))
            return
        }
        val tempFile = File(context.cacheDir, "web_up_${System.nanoTime()}.bin")
        try {
            FileOutputStream(tempFile).use { fos ->
                copyExact(bodyStream, fos, contentLength)
            }
            val res = runBlocking { controller.chroot.writeUploadedBytes(rawPath, tempFile) }
            if (res.isSuccess) {
                logs.info(TAG, "Upload file ke chroot: ${RootShell.normalizeChrootPath(rawPath)} ($contentLength B)")
                sendJson(output, 200, "OK", JSONObject().put("ok", true))
            } else {
                sendJson(output, 500, "Error", JSONObject().put("ok", false).put("error", res.combined))
            }
        } finally {
            tempFile.delete()
        }
    }

    private fun handleFileDownload(rawPath: String, output: OutputStream) {
        if (rawPath.isBlank()) {
            sendJson(output, 400, "Bad Request", JSONObject().put("error", "Parameter path wajib"))
            return
        }
        val norm = RootShell.normalizeChrootPath(rawPath)
        val stage = runBlocking { controller.chroot.stageDownloadFile(norm) }
        if (stage == null) {
            sendJson(output, 404, "Not Found", JSONObject().put("error", "File tidak ditemukan"))
            return
        }
        try {
            val fileName = norm.substringAfterLast('/').ifBlank { "file.bin" }.replace("\"", "_")
            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Content-Length: ${stage.length()}\r\n")
                append("Content-Disposition: attachment; filename=\"$fileName\"\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(Charsets.US_ASCII))
            FileInputStream(stage).use { it.copyTo(output, bufferSize = 32 * 1024) }
            output.flush()
        } finally {
            stage.delete()
        }
    }

    private fun serveStaticAsset(reqPath: String, output: OutputStream) {
        val assetName = when (reqPath) {
            "/", "/index.html" -> "web/index.html"
            "/styles.css" -> "web/styles.css"
            "/app.js" -> "web/app.js"
            else -> "web/index.html"
        }
        val contentType = when {
            assetName.endsWith(".css") -> "text/css; charset=utf-8"
            assetName.endsWith(".js") -> "application/javascript; charset=utf-8"
            assetName.endsWith(".svg") -> "image/svg+xml"
            else -> "text/html; charset=utf-8"
        }
        try {
            val bytes = context.assets.open(assetName).use { it.readBytes() }
            sendBytes(output, 200, "OK", contentType, bytes)
        } catch (_: Exception) {
            sendBytes(output, 404, "Not Found", "text/plain; charset=utf-8", "Asset not found".toByteArray())
        }
    }

    private fun resolveAuthRole(headers: Map<String, String>): String? {
        val auth = headers["authorization"]
        if (auth != null && auth.startsWith("Bearer ", ignoreCase = true)) {
            val bearer = auth.substring(7).trim()
            if (bearer.isNotEmpty() && prefs.apiToken.isNotBlank() && constantTimeEquals(bearer, prefs.apiToken)) {
                return ROLE_ADMIN
            }
            if (bearer.isNotEmpty()) {
                val info = sessions[bearer]
                if (info != null) {
                    if (System.currentTimeMillis() > info.expiresAt) {
                        sessions.remove(bearer)
                        return null
                    }
                    return info.role
                }
            }
            return null
        }
        val token = extractToken(headers) ?: return null
        val info = sessions[token] ?: return null
        if (System.currentTimeMillis() > info.expiresAt) {
            sessions.remove(token)
            return null
        }
        return info.role
    }

    private fun extractToken(headers: Map<String, String>): String? {
        val auth = headers["authorization"]
        if (auth != null && auth.startsWith("Bearer ", ignoreCase = true)) {
            return auth.substring(7).trim().takeIf { it.isNotEmpty() }
        }
        val cookieHeader = headers["cookie"] ?: return null
        for (pair in cookieHeader.split(';')) {
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx).trim() == "pvps_session") {
                return pair.substring(idx + 1).trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun readJsonBody(input: InputStream, contentLength: Long): JSONObject {
        val safeLen = contentLength.coerceIn(0L, MAX_JSON_BYTES).toInt()
        if (safeLen == 0) return JSONObject()
        val buf = ByteArrayOutputStream(safeLen)
        copyExact(input, buf, safeLen.toLong())
        return try {
            JSONObject(buf.toString(Charsets.UTF_8.name()))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun copyExact(input: InputStream, output: OutputStream, length: Long) {
        val buf = ByteArray(16 * 1024)
        var remaining = length
        while (remaining > 0) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = input.read(buf, 0, toRead)
            if (read <= 0) break
            output.write(buf, 0, read)
            remaining -= read
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(Charsets.ISO_8859_1.name())
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                baos.write(b)
                if (baos.size() > 8192) break
            }
        }
        return baos.toString(Charsets.ISO_8859_1.name())
    }

    private fun sendJson(
        output: OutputStream,
        code: Int,
        status: String,
        body: JSONObject,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        sendBytes(output, code, status, "application/json; charset=utf-8", body.toString().toByteArray(Charsets.UTF_8), extraHeaders)
    }

    private fun sendBytes(
        output: OutputStream,
        code: Int,
        status: String,
        contentType: String,
        bytes: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $status\r\n")
        sb.append("Content-Type: $contentType\r\n")
        sb.append("Content-Length: ${bytes.size}\r\n")
        sb.append("X-Content-Type-Options: nosniff\r\n")
        sb.append("X-Frame-Options: SAMEORIGIN\r\n")
        sb.append("Referrer-Policy: no-referrer\r\n")
        sb.append("Cache-Control: no-store\r\n")
        extraHeaders.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        if (bytes.isNotEmpty()) output.write(bytes)
        output.flush()
    }

    private fun generateSessionToken(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private data class SessionInfo(val role: String, val expiresAt: Long)
    private data class FailureBucket(var count: Int = 0, var blockedUntil: Long = 0L)

    companion object {
        const val TAG = "WebPanel"
        const val ROLE_ADMIN = "admin"
        const val ROLE_VIEWER = "viewer"
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_JSON_BYTES = 2L * 1024 * 1024
        private const val MAX_UPLOAD_BYTES = 100L * 1024 * 1024
        private const val SESSION_TTL_MS = 24L * 60 * 60 * 1000
        private const val MAX_LOGIN_FAILURES = 6
        private const val LOCKOUT_MS = 30_000L

        private val VIEWER_ALLOWED_GET_PATHS = setOf(
            "/api/health",
            "/api/status",
            "/api/logs",
            "/api/files",
            "/api/files/read",
            "/api/files/search",
            "/api/toolbox/status",
        )

        fun isViewerAllowed(method: String, path: String): Boolean {
            if (path == "/api/logout") return true
            return method.equals("GET", ignoreCase = true) && path in VIEWER_ALLOWED_GET_PATHS
        }

        fun constantTimeEquals(a: String, b: String): Boolean {
            val md = MessageDigest.getInstance("SHA-256")
            val digestA = md.digest(a.toByteArray(Charsets.UTF_8))
            md.reset()
            val digestB = md.digest(b.toByteArray(Charsets.UTF_8))
            return MessageDigest.isEqual(digestA, digestB)
        }

        fun parseQuery(query: String): Map<String, String> {
            if (query.isBlank()) return emptyMap()
            return query.split('&').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else {
                    val k = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                    val v = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                    k to v
                }
            }.toMap()
        }
    }
}
