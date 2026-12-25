#!/usr/bin/env bash
# Rilis PocketVPS satu perintah memakai GitHub CLI (gh), mengikuti alur PureWave.
#
# Pemakaian:
#   bash scripts/release.sh 1.0.1 "Catatan rilis singkat..."
#   NOTES_FILE=/path/catatan.md bash scripts/release.sh 1.0.1 "Judul komit"
#   DRY=1 bash scripts/release.sh 1.0.1 "uji coba"   # simulasi tanpa mengubah apa pun
#
# Prasyarat: JAVA_HOME, ANDROID_HOME, properti signing di ~/.gradle/gradle.properties
# (lihat docs/KEYS.md), dan `gh auth status` yang hijau.
set -euo pipefail

VERSION="${1:?pakai: bash scripts/release.sh <versionName> \"<catatan rilis>\"}"
NOTES="${2:-Perbaikan dan peningkatan stabilitas.}"
if [[ -n "${NOTES_FILE:-}" && -f "${NOTES_FILE}" ]]; then
  NOTES_SUBJECT="$NOTES"
  NOTES_ARGS=(--notes-file "$NOTES_FILE")
else
  NOTES_SUBJECT="$NOTES"
  NOTES_ARGS=(--notes "$NOTES")
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

REPO="Aswhalen82/PocketVPS"
TAG="v$VERSION"
# Sidik jari sertifikat kunci rilis aktif (docs/KEYS.md).
KEY_FPR="06e63de3fbb331b92ff71750f99095a86b3597e40d75dd374c48f7738405c8a5"

ANDROID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
BT="$(ls -d "$ANDROID_SDK"/build-tools/* | sort -V | tail -1)"
APK_OUT="app/build/outputs/apk/release/app-release.apk"
DIST_APK="dist/PocketVPS-$TAG-release.apk"

if [[ -n "${DRY:-}" ]]; then
  echo "[DRY] bump versi ke $VERSION → testReleaseUnitTest → assembleRelease (R8)"
  echo "[DRY] verifikasi non-debuggable + badging + sertifikat harus $KEY_FPR"
  echo "[DRY] $DIST_APK + .sha256 → commit & push → gh release create $TAG --latest"
  echo "[DRY] unduh balik aset & cocokkan sha256"
  exit 0
fi

command -v gh >/dev/null || { echo "gh tidak ada di PATH"; exit 2; }
gh auth status >/dev/null 2>&1 || { echo "gh belum login"; exit 2; }

echo "== 1. bump versi ke $VERSION =="
python3 - "$VERSION" <<'PY'
import re, sys, pathlib
version = sys.argv[1]
if not re.match(r"^\d+\.\d+\.\d+$", version):
    raise SystemExit("versionName harus format X.Y.Z")
p = pathlib.Path("app/build.gradle.kts")
src = p.read_text(encoding="utf-8")
code = int(re.search(r"versionCode\s*=\s*(\d+)", src).group(1))
current = re.search(r'versionName\s*=\s*"([\d.]+)"', src).group(1)
if current == version:
    print(f"   versi sudah {version} — versionCode tetap {code}")
else:
    code += 1
    src = re.sub(r"versionCode\s*=\s*\d+", f"versionCode = {code}", src, count=1)
    src = re.sub(r'versionName\s*=\s*"[\d.]+"', f'versionName = "{version}"', src, count=1)
    p.write_text(src, encoding="utf-8")
    print(f"   versionCode={code} versionName={version}")
PY

echo "== 2. unit test & build rilis (R8 + shrink) =="
chmod +x gradlew
./gradlew :app:testReleaseUnitTest :app:lintVitalRelease :app:assembleRelease --no-daemon | grep -E "^BUILD" || { echo "build gagal"; exit 5; }
[ -f "$APK_OUT" ] || { echo "APK rilis tidak terbentuk ($APK_OUT) — pastikan ~/.gradle/gradle.properties sudah diatur (docs/KEYS.md)"; exit 5; }

echo "== 3. verifikasi identitas, non-debuggable & tanda tangan =="
BADGING="$("$BT/aapt2" dump badging "$APK_OUT")"
echo "$BADGING" | grep -E "^package:"
echo "$BADGING" | grep -q "^package: name='com.pocketvps.app' " || { echo "GAGAL: package ID salah"; exit 6; }
if echo "$BADGING" | grep -q "application-debuggable"; then
  echo "GAGAL: APK release masih debuggable!"
  exit 6
fi

CERT_FILE="$(mktemp)"
trap 'rm -f "$CERT_FILE"' EXIT
"$BT/apksigner" verify --print-certs "$APK_OUT" > "$CERT_FILE" 2>&1
grep -E "Signer #1 certificate SHA-256 digest" "$CERT_FILE"
NEW_FPR="$(grep -m1 'Signer #1 certificate SHA-256 digest' "$CERT_FILE" | awk '{print $NF}')"
if [ "$NEW_FPR" != "$KEY_FPR" ]; then
  echo "GAGAL: sertifikat ($NEW_FPR) bukan kunci rilis aktif ($KEY_FPR) — jangan dirilis."
  exit 6
fi
echo "   tanda tangan cocok dengan kunci rilis aktif"

echo "== 4. artefak dist =="
mkdir -p dist
cp "$APK_OUT" "$DIST_APK"
sha256sum "$DIST_APK" | tee "$DIST_APK.sha256"
ls -lh "$DIST_APK" | awk '{print "   ukuran:", $5}'

echo "== 5. commit & push =="
git add -A
if ! git diff --cached --quiet; then
  git commit -m "$TAG: $NOTES_SUBJECT"
  git push origin main
fi

echo "== 6. GitHub Release (langsung Latest) =="
gh release create "$TAG" --repo "$REPO" \
  --title "PocketVPS $TAG" "${NOTES_ARGS[@]}" --latest \
  "$DIST_APK" "$DIST_APK.sha256"

echo "== 7. verifikasi aset rilis =="
VERIFY_DIR="$(mktemp -d)"
trap 'rm -rf "$VERIFY_DIR" "$CERT_FILE"' EXIT
gh release download "$TAG" --repo "$REPO" --pattern '*.apk' --dir "$VERIFY_DIR" --clobber
L="$(awk '{print $1}' "$DIST_APK.sha256")"
R="$(sha256sum "$VERIFY_DIR"/*.apk | awk '{print $1}')"
if [ "$L" = "$R" ]; then
  echo "   sha256 lokal == aset GitHub ($L)"
else
  echo "   TIDAK COCOK: lokal=$L github=$R"
  exit 8
fi
echo "SELESAI: https://github.com/$REPO/releases/tag/$TAG"
