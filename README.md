# PocketVPS — Android Rooted Linux Server (VPS)

**PocketVPS** adalah aplikasi Android (Kotlin + Jetpack Compose) untuk mengubah HP Android yang **sudah root** (Magisk / KernelSU / APatch) menjadi **server Linux penuh (chroot)** layaknya VPS mini yang aktif 24/7.

## Fitur Utama

- **Full Linux Chroot (Native Kernel Performance)**
  - Unduh & pasang otomatis **Alpine Linux minirootfs** terbaru (~4 MB) lengkap dengan **verifikasi SHA-256** sesuai arsitektur CPU (`aarch64`, `armv7`, `x86_64`, `x86`).
  - Mendukung impor rootfs lokal (`.tar.gz` / `.tar.xz`) atau URL custom (Ubuntu/Debian/Alpine).
  - Menangani otomatis kebutuhan chroot di Android: bind-mount `/proc`, `/sys`, `/dev`, `/dev/pts`, `/dev/shm`, `/etc/resolv.conf`, grup jaringan `aid_inet` (`3003`), serta isolasi environment (`env -i` agar `LD_PRELOAD`/`LD_LIBRARY_PATH` Android tidak merusak binary Linux).
  - Dukungan script startup custom di `/etc/pocketvps/services.sh`.
- **OpenSSH & SFTP Server Asli**
  - Bootstrap otomatis OpenSSH + `internal-sftp` + `bash`, `curl`, `wget`, `nano`, `htop`, `sudo`, `iproute2`, `ca-certificates`.
  - Port SSH fleksibel (default `2222`, bisa diubah ke `22`), password root acak kuat yang bisa dilihat/diganti di Settings, serta dukungan SSH Public Key (`authorized_keys`).
- **Web Admin Panel (Offline, Tanpa CDN Eksternal)**
  - Server HTTP/1.1 bawaan tanpa dependency pihak ketiga berjalan di Foreground Service (default port `8080`).
  - Login aman dengan password acak kuat (perbandingan SHA-256 *constant-time*, cookie `HttpOnly; SameSite=Strict`, rate-limit brute-force).
  - Overview realtime (CPU sparkline, RAM, Storage, Baterai/Suhu, Uptime, IP), Web Terminal, File Manager (browse, edit teks, upload/download binary, mkdir, hapus dengan proteksi *path traversal*), One-Tap Stack Installer, kontrol Tunnel, dan Logs.
- **Stack Server Satu Klik**
  - Nginx Web Server
  - Python 3 + Pip + Virtualenv
  - Node.js + npm
  - Git & Build Essentials (`gcc`, `make`, `musl-dev`, `tmux`)
  - SQLite & Redis
- **Akses Publik & Solusi CGNAT**
  - Integrasi **Cloudflare Tunnel (`cloudflared`)** langsung dari dalam chroot:
    - **Quick Tunnel** (`*.trycloudflare.com` HTTPS gratis tanpa domain).
    - **Named Tunnel** menggunakan token Cloudflare untuk domain pribadi.
  - Deteksi & panduan **Tailscale** (mesh VPN privat / SSH jarak jauh) dan **Ngrok** (`ngrok tcp 2222`).
- **24/7 Background Service**
  - Foreground Service (`specialUse` sesuai Android 14/15/16).
  - CPU Partial `WakeLock` + `WifiLock` (`LOW_LATENCY`).
  - Auto-start saat HP reboot (`BOOT_COMPLETED`).
  - Tombol pintasan matikan optimasi baterai (Doze mode).
  - Watchdog peringatan suhu baterai tinggi.

---

## Cara Pakai di HP Android (Root)

1. Install file APK (`app-debug.apk`).
2. Buka **PocketVPS** dan izinkan notifikasi + akses **Root (`su`)** saat diminta Magisk / KernelSU / APatch.
3. Buka tab **Setelan**, lalu ketuk **Matikan Optimasi Baterai (Wajib 24/7)**. Catat / salin **Password Web Admin Panel** dan **Password Root SSH**.
4. Buka tab **Linux** → ketuk **Install Alpine Linux Terbaru + SSH**. Tunggu hingga proses unduh, ekstrak, dan bootstrap OpenSSH selesai.
5. Kembali ke tab **Home** → ketuk **Nyalakan Server 24/7**.
6. Akses dari laptop / HP lain di Wi-Fi yang sama:
   - **Web Panel**: `http://<IP-HP>:8080`
   - **SSH**: `ssh root@<IP-HP> -p 2222`
   - **SFTP**: `sftp -P 2222 root@<IP-HP>` (atau pakai WinSCP / FileZilla / Cyberduck)
7. *(Opsional)* Ingin akses dari internet luar rumah? Buka tab **Tunnel** → **Pasang cloudflared di Chroot** → **Quick Tunnel** (atau masukkan token Named Tunnel).

> **Tips Keamanan & Hardware 24/7**
> - Menyalakan HP terus-menerus sambil di-charge bisa membuat baterai panas atau kembung. Gunakan charger berkualitas, letakkan di tempat berventilasi, dan pertimbangkan fitur **Charge Limit / Bypass Charging** (mis. ACC Magisk module di 50–70%).
> - Untuk akses SSH dari internet, **Tailscale** atau **Cloudflare Tunnel** jauh lebih aman daripada membuka port forwarding router langsung.

---

## Struktur Project

```text
.
├── .github/workflows/build-apk.yml   # GitHub Actions CI (unit test + build APK)
├── app/src/main/
│   ├── assets/web/                   # Web Admin Panel (HTML/CSS/JS offline)
│   └── java/com/pocketvps/app/
│       ├── core/                     # RootShell, ChrootManager, SystemMonitor, TunnelManager
│       ├── data/                     # VpsPrefs, LogStore
│       ├── model/                    # Domain models
│       ├── server/                   # Embedded AdminHttpServer & JsonCodec
│       ├── service/                  # VpsForegroundService, BootReceiver, VpsController
│       └── ui/                       # Material 3 Dark Compose theme, components & 5 screens
└── app/src/test/                     # Unit tests (YAML parser, shell escaping, auth/security)
```

## Build Lokal (Full Release)

Prasyarat: **JDK 17+**, **Android SDK (API 35)**, `ANDROID_HOME` sudah di-set.

```bash
chmod +x gradlew
./gradlew testReleaseUnitTest

# Buat keystore release permanen sekali saja (simpan baik-baik, JANGAN di-commit ke git):
keytool -genkeypair -keystore pocketvps-release.jks -storetype PKCS12 \
  -alias pocketvps-release -keyalg RSA -keysize 4096 -validity 10000

# Build Full Signed Release APK (R8 minify + shrinkResources + non-debuggable):
RELEASE_KEYSTORE_PATH="$PWD/pocketvps-release.jks" \
RELEASE_KEYSTORE_PASSWORD="PASSWORD_KAMU" \
RELEASE_KEY_ALIAS="pocketvps-release" \
RELEASE_KEY_PASSWORD="PASSWORD_KAMU" \
./gradlew assembleRelease
```

Hasil Full Release APK:
- `app/build/outputs/apk/release/app-release.apk`

### GitHub Actions Release Signing (Permanen)
Workflow [build-apk.yml](.github/workflows/build-apk.yml) otomatis membuat & mengunggah **Full Signed Release APK** (`PocketVPS-v1.0.0-release.apk`) tanpa debug APK. Agar tanda tangan aplikasi selalu konsisten saat update di masa depan, tambahkan 4 Repository Secrets di GitHub (**Settings → Secrets and variables → Actions**):
- `KEYSTORE_BASE64`: hasil `base64 -w0 pocketvps-release.jks`
- `KEYSTORE_PASSWORD`: password keystore
- `KEY_ALIAS`: alias key (mis. `pocketvps-release`)
- `KEY_PASSWORD`: password key

*(Jika secrets belum diisi, CI akan otomatis membuat RSA-4096 release keystore sementara dengan peringatan agar build tetap menghasilkan full release APK yang langsung bisa dipasang.)*
