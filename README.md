<div align="center">
  <img src="assets/icon.svg" width="128" height="128" alt="PocketVPS Icon" />

  <h1>PocketVPS</h1>
  <p><strong>Ubah HP Android (Root maupun Non-Root) menjadi Server Linux VPS Penuh 24/7</strong></p>

  <p>
    <img alt="Version" src="https://img.shields.io/badge/version-v1.5.0-22D3EE?style=for-the-badge" />
    <img alt="Platform" src="https://img.shields.io/badge/Android-8.0%2B%20(Root%20%2F%20Non--Root)-10B981?style=for-the-badge&logo=android&logoColor=white" />
    <img alt="Tech" src="https://img.shields.io/badge/Kotlin%20%7C%20Compose-Material%203-38BDF8?style=for-the-badge&logo=kotlin&logoColor=white" />
    <img alt="Build" src="https://img.shields.io/badge/Release-R8%20Signed%20APK-F59E0B?style=for-the-badge" />
  </p>

  <p>
    <a href="#fitur-utama">Fitur Utama</a> •
    <a href="#navigasi-aplikasi">Navigasi</a> •
    <a href="#daftar-distro--stack-server">Distro &amp; Stack</a> •
    <a href="#cara-pakai">Cara Pakai</a> •
    <a href="#arsitektur">Arsitektur</a> •
    <a href="#build--rilis">Build &amp; Rilis</a> •
    <a href="#changelog">Changelog</a>
  </p>
</div>

---

**PocketVPS** adalah aplikasi Android native (Kotlin + Jetpack Compose + Material 3) dengan mode **Dual Runtime**:
- **Root (`chroot`)** — Magisk / KernelSU / APatch dengan performa kernel native & dukungan semua port.
- **Non-Root (`PRoot`)** — berjalan tanpa root memakai binary `libproot.so` + `libproot-loader.so` bawaan (`arm64-v8a` & `x86_64`) dan ekstraktor `.tar.gz`/`.tar.xz` pure-Java (port `>= 1024`).

Tersedia pilihan **`Auto`**, **`Root`**, atau **`PRoot`** langsung di tab **Home** maupun **Setelan**.

> **Persyaratan:** Android **8.0+ (API 26)**, Target SDK **35** (Android 15). Mode Non-Root (`PRoot`) mendukung `arm64-v8a` dan `x86_64`. Lihat atribusi lisensi komponen di [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

---

## Fitur Utama

### 1. Terminal Interaktif Gaya Termux (`Shell`)
- **Multi-tab persisten** (`Linux #1`, `+`, `×`) untuk mode **Linux Chroot** maupun **Android Root**.
- Mendukung **PTY interaktif** via `python3` (badge `PTY`) dengan fallback otomatis ke `bash -i` / `sh -i` (badge `PIPE`).
- Rendering warna **ANSI SGR** langsung di layar, pilihan ukuran font (`A-` / `A+`), `Keep Screen On`, tombol Copy / Clear / Restart, dan panel perintah cepat.
- **Extra Keys Bar**: `ESC`, `CTRL` (*sticky toggle*), `TAB`, `↑` `↓` `←` `→`, `^C`, `^D`, `^L`, `|`, `/`, `-`, `~`, `HOME`, `END`, plus riwayat perintah.

### 2. Full Linux Chroot (Multi-Distro)
- Unduh & ekstrak otomatis sesuai arsitektur CPU (`aarch64`, `armv7`, `armhf`, `x86_64`, `x86`) dengan verifikasi **SHA-256** untuk arsip resmi.
- Mendukung **URL custom** dan **impor tarball lokal** (`.tar.gz` / `.tar.xz`).
- Menangani otomatis kebutuhan Android: bind-mount `/proc`, `/sys`, `/dev`, `/dev/pts`, `/dev/shm` (dengan dukungan `su -mm` mount-master), DNS `/etc/resolv.conf`, serta isolasi environment (`chroot "$ROOTFS" /bin/sh -c` tanpa `LD_PRELOAD`/`LD_LIBRARY_PATH` Android).
- Dukungan startup script otomatis di `/etc/pocketvps/services.sh`.

### 3. File Manager & SFTP/SSH Key Hub (`Files`)
- **File Manager native**: bookmark cepat (`/root`, `/var/www/apps`, `/var/www/html`, `/etc/nginx`, `/etc/pocketvps`, `/var/log`, `/mnt/sdcard`, `/`), input path, pencarian file, buat file/folder baru, editor teks, upload & export file ke HP (SAF), `Rename`, `Chmod` (`644`/`755`/`600`/`777` + custom), `Zip` / `Extract` (`.zip`, `.tar.gz`, `.tgz`, `.tar.xz`, `.tar`), serta proteksi penghapusan path sistem.
- **SFTP & SSH Key Hub**: URL `sftp://root@IP:PORT/var/www/apps` dan perintah `sftp` / `scp` siap salin, generator keypair **`ed25519`**, editor `authorized_keys`, toggle `PasswordAuthentication`, dan daftar sesi SSH aktif (`who`).

### 4. Deploy Web, Git & Bot WA (`Apps → Deploy`)
- Clone & jalankan aplikasi langsung dari **repository Git** (dengan tombol **`Pull`** untuk update & restart).
- Deploy website dari file **`.zip`** atau **`.html`** lokal.
- Generator starter **Bot WA (Baileys)** yang ringan tanpa Chromium.
- Dukungan konfigurasi Nginx / PHP-FPM, manajemen proses via **PM2 / `nohup`**, viewer log aplikasi, dan hapus app.

### 5. VPS Toolbox (`Apps → Toolbox`)
- **Cron Scheduler**: aktif/nonaktifkan `crond`, preset jadwal cepat, tambah & hapus cron job.
- **Port Aktif & Proses**: daftar port `LISTEN` (termasuk fallback dekode `/proc/net/tcp` & `/proc/net/tcp6`) dan proses Linux teratas lengkap dengan tombol **`TERM`** / **`KILL`**.
- **Backup & Restore**: arsip `.tar.gz` (`/var/www/apps`, `/var/www/html`, `/etc/pocketvps`, `/root/.ssh`, `/etc/nginx`) ke `/sdcard/PocketVPS-Backup` dan restore via SAF.
- **Utilitas Sistem**: pengubah **Timezone** (`Asia/Jakarta`, `Asia/Makassar`, `Asia/Jayapura`, `UTC`), editor inline `/etc/pocketvps/services.sh` (otomatis `chmod 755`), pembersih cache paket/npm/pip, serta **Diagnostik Jaringan** (DNS lookup, ping `1.1.1.1`, WAN IP, interface).

### 6. Web Admin Panel (Offline, Tanpa CDN)
- Server **HTTP/1.1 embedded** bawaan (default port `8080`) tanpa dependency eksternal maupun CDN — tetap jalan meski tanpa internet.
- Autentikasi password acak kuat (perbandingan SHA-256 *constant-time*, cookie `HttpOnly; SameSite=Strict`, rate-limit brute-force).
- Fitur lengkap di browser: **Overview realtime**, **Terminal**, **File Manager** (bookmarks, search, new file, rename, chmod, zip/extract, upload/download), **Deploy & Apps**, **Services & Stack**, **Toolbox** (cron, ports, processes, backup, timezone, `services.sh`), **Tunnel Publik**, dan **Logs**.

### 7. Akses Publik & Solusi CGNAT (`Apps → Tunnel`)
- **Cloudflare Tunnel (`cloudflared`)**:
  - **Quick Tunnel**: URL HTTPS publik instan `*.trycloudflare.com` tanpa domain.
  - **Named Tunnel**: hubungkan ke domain pribadi memakai token Cloudflare.
- Deteksi & panduan cepat **Tailscale** (mesh VPN privat) dan **Ngrok** (`ngrok tcp 2222`).

### 8. Monitoring Realtime & Layanan 24/7
- Tile **CPU**, **RAM**, **Storage**, **Baterai & Suhu** (tegangan, arus mA, estimasi daya W, status kesehatan), serta **Jaringan Live** (RX/TX speed & total) dengan grafik sparkline.
- **Foreground Service** (`specialUse`, sesuai Android 14/15), CPU Partial `WakeLock` + `WifiLock` (`LOW_LATENCY`), auto-start saat boot (`BOOT_COMPLETED`), pintasan nonaktifkan optimasi baterai, dan watchdog suhu.

---

## Navigasi Aplikasi

| Tab Bawah | Isi |
| --- | --- |
| **Home** | Status root/chroot/SSH/Web/Tunnel, kontrol layanan 24/7, monitoring resource realtime, tombol **Setelan** (ikon gir) |
| **Linux** | Katalog multi-distro, URL/tarball custom, kontrol mount/unmount/SSH, **Terminal Installer** live, dan 9 Stack Server |
| **Files** | Segmented tab: **File Manager** & **SFTP & SSH Key** |
| **Shell** | Terminal interaktif gaya Termux (multi-tab, PTY, ANSI colors, extra keys bar) |
| **Apps** | Segmented tab: **Deploy** · **Tunnel** · **Toolbox** |

---

## Daftar Distro & Stack Server

### Distro Linux Tersedia
| Distro | Package Manager | Format / Sumber | Perkiraan Ukuran |
| --- | --- | --- | --- |
| **Alpine Linux (Terbaru)** *(disarankan)* | `apk` | Minirootfs `.tar.gz` (SHA-256) | ~4 MB |
| **Ubuntu 24.04 LTS** | `apt` | Ubuntu Base `.tar.gz` (SHA-256) | ~30 MB |
| **Debian 12 Bookworm** | `apt` | LXC `.tar.xz` | ~80 MB |
| **Debian 13 Trixie** | `apt` | LXC `.tar.xz` | ~85 MB |
| **Kali Linux** | `apt` | LXC `.tar.xz` | ~110 MB |
| **Arch Linux** | `pacman` | LXC `.tar.xz` | ~130 MB |

### Stack Server Satu Klik
Setiap stack terdeteksi otomatis di dalam chroot — tombol berubah menjadi **`Terpasang`** (terkunci) beserta info versi, dengan opsi **`Perbarui`** bila ingin menginstal ulang/memperbarui.

| Stack | Komponen Utama |
| --- | --- |
| **Nginx Web Server** | `nginx`, `unzip`, `jq` |
| **Node.js + npm** | `nodejs`, `npm` |
| **Bot WA & Media Tools** | `nodejs`, `npm`, `git`, `ffmpeg`, `imagemagick`, `libwebp-tools`/`webp`, `tmux`, `screen`, `pm2` |
| **PM2 Process Manager** | `nodejs`, `npm`, `tmux`, `screen`, `jq`, `pm2` |
| **Python 3 + Pip** | `python3`, `pip`, `virtualenv`/`venv` |
| **PHP 8.3 + FPM + Composer** | `php`/`php83`, `fpm`, `curl`, `mbstring`, `mysql`, `sqlite`, `composer` |
| **Git & Build Essentials** | `git`, `gcc`/`build-essential`/`base-devel`, `tmux`, `zip`/`unzip`, `rsync`, `jq` |
| **SQLite, Redis & MariaDB Client** | `sqlite`, `redis`, `mariadb-client` |
| **Go (Golang)** | `go` / `golang` |

---

## Arsitektur

```mermaid
flowchart LR
  subgraph Phone["HP Android (Root)"]
    UI["Jetpack Compose UI\n(5 Tab + Material 3)"]
    SVC["VpsForegroundService\n(WakeLock + WifiLock + Boot)"]
    HTTP["AdminHttpServer\nHTTP/1.1 Offline (:8080)"]
    CTRL["VpsController\n(StateFlow + Console)"]
    CHROOT["Linux Chroot\n/data/local/pocketvps/rootfs"]
    UI --> CTRL
    SVC --> HTTP
    SVC --> CTRL
    HTTP --> CTRL
    CTRL -->|"su [-mm] / chroot"| CHROOT
    CHROOT --> SSHD["OpenSSH & SFTP (:2222)"]
    CHROOT --> APPS["Nginx / Node / Bot WA / Cron"]
    CHROOT --> TUN["cloudflared / Tailscale / Ngrok"]
  end

  Client["Laptop / HP Lain\n(Browser / SSH / SFTP)"] --> HTTP
  Client --> SSHD
  Internet["Internet Publik (HTTPS)"] --> TUN
```

---

## Cara Pakai

1. Unduh **`PocketVPS-v1.3.0-release.apk`** dari halaman **Releases** dan pasang di HP Android root.
   - *(Rilis `v1.0.0` hingga `v1.2.0` memakai sidik jari sertifikat yang sama, sehingga bisa langsung **update** tanpa uninstall.)*
2. Buka **PocketVPS**, izinkan notifikasi dan akses **Root (`su`)** saat diminta Magisk / KernelSU / APatch.
3. Di tab **Home** → ketuk ikon **Setelan (gir)** → matikan optimasi baterai (*Doze mode*) agar server tidak dihentikan sistem. Catat / salin **Password Web Admin Panel** dan **Password Root SSH**.
4. Buka tab **Linux** → pilih distro (disarankan **Alpine Linux** untuk ringan atau **Ubuntu 24.04 LTS** untuk kompatibilitas npm native) → tunggu unduh, ekstrak, dan bootstrap OpenSSH selesai (pantau langsung di **Terminal Installer**).
5. Kembali ke tab **Home** → ketuk **Nyalakan Server 24/7**.
6. Akses dari perangkat lain di jaringan Wi-Fi yang sama:
   ```bash
   # Web Admin Panel
   http://<IP-HP>:8080

   # SSH
   ssh root@<IP-HP> -p 2222

   # SFTP (CLI / FileZilla / WinSCP / Termius)
   sftp -P 2222 root@<IP-HP>

   # Upload file via SCP
   scp -P 2222 ./website.zip root@<IP-HP>:/var/www/apps/
   ```
7. *(Opsional)* Untuk akses dari luar jaringan/CGNAT, buka tab **Apps → Tunnel** → **Pasang cloudflared** → jalankan **Quick Tunnel** atau masukkan token **Named Tunnel**.

> **Catatan Keamanan & Perawatan Hardware 24/7**
> - Menyalakan HP terus-menerus sambil diisi daya dapat memicu panas berlebih atau baterai kembung. Gunakan charger berkualitas, ventilasi baik, dan pertimbangkan **Charge Limit / Bypass Charging** (misalnya modul ACC di 50–70%).
> - Untuk akses jarak jauh dari internet, gunakan **Cloudflare Tunnel** atau **Tailscale** dibandingkan membuka port forwarding langsung di router.
> - Matikan **Login dengan Password** di tab **Files → SFTP & SSH Key** setelah public key (`authorized_keys`) Anda terpasang.

---

## Struktur Project

```text
.
├── .github/workflows/build-apk.yml   # CI & Release otomatis (verify + signed release)
├── assets/
│   └── icon.svg                      # Ikon vektor aplikasi (untuk dokumentasi)
├── docs/
│   └── KEYS.md                       # Panduan signing & sidik jari sertifikat publik
├── scripts/
│   ├── release.sh                    # Skrip rilis lokal bertanda tangan
│   └── verify_apk.sh                 # Verifikasi signature, versi, alignment & aset web
├── app/src/main/
│   ├── assets/web/                   # Web Admin Panel offline (index.html, styles.css, app.js)
│   └── java/com/pocketvps/app/
│       ├── core/                     # RootShell, ChrootManager, InteractiveTerminal,
│       │                             # AppDeployManager, VpsToolboxManager, TunnelManager,
│       │                             # SystemMonitor, NetworkUtils
│       ├── data/                     # VpsPrefs, LogStore
│       ├── model/                    # Domain models & state
│       ├── server/                   # Embedded AdminHttpServer & JsonCodec
│       ├── service/                  # VpsForegroundService, BootReceiver, VpsController
│       └── ui/
│           ├── components/           # Komponen UI reusable & sparkline
│           ├── screens/              # Dashboard, Linux, FileManager, Terminal,
│           │                         # Deploy, Tunnel, Toolbox, Settings
│           └── theme/                # Material 3 Dark theme (Obsidian + Cyan/Emerald)
└── app/src/test/                     # 37 unit test (ANSI, Cron, Ports, Distro, Security, PRoot, v1.4, v1.5)
```

---

## Build & Rilis

PocketVPS **hanya menerbitkan full release APK** (`isDebuggable = false`, R8 minify, resource shrinking, `zipalign -P 16 4`). Alur rilis mengikuti pola **PureWave**: file `.jks` dan password **tidak pernah disimpan di repository**. Lihat detail lengkap di [docs/KEYS.md](docs/KEYS.md).

### 1. Rilis Otomatis via GitHub Actions
Konfigurasikan 2 Repository Secrets di **Settings → Secrets and variables → Actions**:
- `POCKETVPS_JKS_B64` — isi file `.jks` dalam format Base64.
- `POCKETVPS_JKS_PASSWORD` — password keystore PKCS12.

Setiap push ke `main` dengan kenaikan `versionCode` dan `versionName` otomatis menjalankan:
1. Unit test (`testReleaseUnitTest`) & pemeriksaan build unsigned (`verify`).
2. Build R8 release, cek identitas paket, `zipalign -c -P 16 4`, non-debuggable, dan kecocokan sidik jari SHA-256 sertifikat (`release`).
3. Pembuatan checksum `.sha256` serta publikasi APK ke **GitHub Releases**.

### 2. Build & Verifikasi Lokal
Atur properti signing lokal di `~/.gradle/gradle.properties` (di luar repo, lihat [docs/KEYS.md](docs/KEYS.md)), lalu jalankan:

```bash
chmod +x gradlew scripts/*.sh

# Build & publikasi rilis lokal
bash scripts/release.sh 1.5.0 "Catatan rilis"

# Verifikasi APK yang sudah diunduh/dibangun
bash scripts/verify_apk.sh path/ke/PocketVPS-v1.5.0-release.apk
```

---

## Changelog

- **`v1.5.0` (`versionCode 8`)** — **Estimasi RAM** per distro/stack/tipe app dengan peringatan RAM bebas (`OK`/`TIGHT`/`LOW`), **In-App Self-Updater** (cek rilis GitHub `Aswhalen82/PocketVPS`, verifikasi SHA-256, pasang via `FileProvider`), **API Token Bearer & Akun Viewer (Read-Only)** di Web Admin Panel, **Pull Image Docker / OCI Tanpa Daemon** (Docker Hub & GHCR ke container baru), **Battery Guard** (hysteresis baterai rendah/suhu kritis: Alert / Pause App / Stop Server), serta **Terminal Search, 4 Tema Warna (`Obsidian`/`Dracula`/`Matrix`/`Solarized`) & Sticky `ALT`**.
- **`v1.4.0` (`versionCode 7`)** — **Multi-Container / Multi-Distro** (isolasi rootfs & `l2sDir` per container di Root & PRoot, tambah/ganti/rename/reset/hapus), **Process Supervisor** (auto-restart exponential backoff 5s→60s & urutan start per app), **Shizuku 1-Tap Fix Phantom Process Killer (Android 12+)** + fallback perintah ADB, **Auto-Backup Terjadwal** (harian/mingguan, retensi otomatis & Share Sheet `FileProvider`), **Quick Settings Tile & App Shortcuts** (`Server ON/OFF`, `Buka Shell`, `File Manager`), serta **Secret Masking & Mode Log Hanya di RAM** (batch flush disk + rotasi 1 MB).
- **`v1.3.0` (`versionCode 6`)** — Mode **Dual Runtime (`Auto` / `Root Chroot` / `Non-Root PRoot`)**: bundle binary `libproot.so` & `libproot-loader.so` (`arm64-v8a`, `x86_64`, 16 KB aligned), ekstraktor `.tar.gz`/`.tar.xz` pure-Java (`commons-compress` + `xz`), synthetic `/proc` untuk SELinux non-root, opsi `PROOT_NO_SECCOMP`, File Manager & Terminal & Toolbox adaptif tanpa root, clamping port SSH `>= 1024`, dan `THIRD_PARTY_NOTICES.md`.
- **`v1.2.0` (`versionCode 5`)** — Terminal interaktif gaya Termux (multi-tab, PTY, ANSI SGR, extra keys bar), File Manager lengkap & SFTP/SSH Key Hub (`ed25519`, `authorized_keys`, toggle `PasswordAuthentication`), VPS Toolbox (Cron, Ports, Processes, Backup/Restore, Timezone, `services.sh`, Cache Cleaner, Netdiag), navigasi 5 tab, dan parity Web Admin Panel.
- **`v1.1.0` (`versionCode 4`)** — Katalog multi-distro (Alpine, Ubuntu 24.04 LTS, Debian 12/13, Kali, Arch), 9 stack server dengan status `Terpasang` / `Perbarui`, serta Deploy Web/Git/Bot WA (`AppDeployManager` & `DeployScreen`).
- **`v1.0.2`** — Perbaikan eksekusi chroot `chroot: exec /bin/env: No such file or directory (exit 127)` dengan memanggil `chroot "$ROOTFS" /bin/sh -c` langsung.
- **`v1.0.1`** — Perbaikan repo Alpine `main` + `community` dengan fallback HTTP mirror, dukungan `su -mm`, streaming Terminal Installer karakter per karakter, serta monitoring resource 2×2 dengan sparkline.
- **`v1.0.0`** — Rilis awal PocketVPS dengan Alpine chroot, OpenSSH/SFTP, Web Admin Panel offline, Cloudflare Tunnel, Foreground Service 24/7, dan pipeline rilis CI 2-secret tanpa keystore di repo.
