# Kunci Rilis PocketVPS & Cadangannya

Dokumen ini **tidak berisi rahasia/password** — hanya identitas kunci rilis aktif, daftar cadangan wajib, dan cara menandatangani rilis mengikuti alur **PureWave** (file `.jks` dan password disimpan **di luar repo**).

## Kenapa File `.jks` Tidak Disimpan di Repo?

Android hanya menerima update APK jika sertifikat penandatangannya sama dengan versi yang sudah terpasang. Jika repository suatu saat diubah menjadi `Public`, file `.jks` yang ada di repo akan bocor ke siapa pun.

> **Catatan riwayat git**: File `app/keystore/` sempat ter-commit di `d578747` sebelum dihapus pada commit berikutnya. Selama repo `Aswhalen82/3D` tetap **Private**, ini aman untuk pemakaian pribadi. Jika suatu saat ingin menjadikan repo **Public**, bersihkan riwayat git atau buat keystore baru sebelum mempublikasikan repo.

## Identitas Kunci Aktif

- **Format**: `PKCS12`
- **Alias**: `pocketvps-release`
- **Algoritma**: `RSA 4096-bit` (`SHA384withRSA`)
- **DN**: `CN=PocketVPS Release, OU=Android, O=PocketVPS, L=Jakarta, C=ID`
- **Masa berlaku**: `2026-12-25` → `2054-05-12` (10.000 hari)
- **Sertifikat SHA-256**: `06e63de3fbb331b92ff71750f99095a86b3597e40d75dd374c48f7738405c8a5`
- **Sertifikat SHA-1**: `40d000342d9ba96d3df1bcb79caeec06c7d48ebe`
- **SHA-256 file `.jks`**: `4b1842f40f344a88d89d584335492930b36bdc116c3f359b8ab237c826dc0076`

Baik `.github/workflows/build-apk.yml` maupun `scripts/release.sh` akan **otomatis membatalkan rilis** jika sidik jari SHA-256 APK berbeda dari nilai di atas.

## 1. Jalur Otomatis: GitHub Actions (Cukup 2 Secrets)

Tambahkan hanya **2 secret** di GitHub (**Settings → Secrets and variables → Actions**):

| Secret | Isi |
|---|---|
| `POCKETVPS_JKS_B64` | Isi file `pocketvps-release.jks.base64.txt` (satu baris Base64) |
| `POCKETVPS_JKS_PASSWORD` | Password keystore PKCS12 (`storePassword` = `keyPassword`) |

Alias `pocketvps-release` sudah tertulis di workflow. Setelah 2 secret diisi, setiap push ke `main` dengan `versionName` baru otomatis:
1. Build release (`R8` + `shrinkResources`, non-debuggable).
2. Verifikasi `zipalign -c -P 16 4`, `package: name='com.pocketvps.app'`, dan kenaikan `versionCode`.
3. Sign dengan `apksigner` & cocokkan fingerprint SHA-256.
4. Buat checksum `.sha256` & terbitkan otomatis ke **GitHub Releases** (`--latest`).

## 2. Jalur Lokal: `scripts/release.sh` (Tanpa Upload Keystore)

Simpan file `.jks` di luar repo, misalnya `~/keystores/pocketvps-release.jks`, lalu tambahkan ke `~/.gradle/gradle.properties`:

```properties
pocketvpsStoreFile=/home/KAMU/keystores/pocketvps-release.jks
pocketvpsStorePass=PASSWORD_KAMU
pocketvpsKeyAlias=pocketvps-release
pocketvpsKeyPass=PASSWORD_KAMU
```

Lalu jalankan satu perintah:

```bash
bash scripts/release.sh 1.0.1 "Catatan rilis baru"
```

## Yang Wajib Dicadangkan

1. File `pocketvps-release.jks` (atau `pocketvps-release.jks.base64.txt`) di minimal 2 lokasi terpisah (cloud pribadi + penyimpanan offline).
2. Password keystore di password manager terpisah dari file `.jks`.
3. Uji pemulihan sekali:
   ```bash
   keytool -list -v -keystore /path/ke/pocketvps-release.jks -alias pocketvps-release
   ```
   Pastikan nilai `SHA256` cocok dengan sidik jari di atas.
