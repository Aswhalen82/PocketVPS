#!/usr/bin/env bash
# Verifikasi APK PocketVPS: tanda tangan, non-debuggable, identitas paket, sha256, dan aset web panel.
#
# Pemakaian: bash scripts/verify_apk.sh 1.0.0
#            atau: bash scripts/verify_apk.sh /path/to/PocketVPS-v1.0.0-release.apk
set -uo pipefail

ARG="${1:?pakai: bash scripts/verify_apk.sh <versionName|path-apk>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

ANDROID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
BT="$(ls -d "$ANDROID_SDK"/build-tools/* | sort -V | tail -1)"
EXPECTED_FPR="06e63de3fbb331b92ff71750f99095a86b3597e40d75dd374c48f7738405c8a5"

if [[ -f "$ARG" ]]; then
  APK="$ARG"
else
  APK="dist/PocketVPS-v$ARG-release.apk"
fi
ok=0

[[ -f "$APK" ]] || { echo "GAGAL: $APK tidak ada"; exit 1; }

echo "== tanda tangan =="
CERT="$("$BT/apksigner" verify --print-certs "$APK" 2>/dev/null || true)"
echo "$CERT" | grep -E "^Signer #1 (certificate DN|certificate SHA-256 digest)" || true
"$BT/apksigner" verify "$APK" && echo "   apksigner verify: OK" || ok=1
echo "$CERT" | grep -Fx "Signer #1 certificate SHA-256 digest: $EXPECTED_FPR" >/dev/null \
  && echo "   fingerprint cocok dengan kunci aktif" \
  || { echo "   PERINGATAN: fingerprint berbeda dari docs/KEYS.md"; ok=1; }

echo "== identitas paket =="
BADGING="$("$BT/aapt2" dump badging "$APK")"
echo "$BADGING" | grep -E "^package:|^application-label:'"
echo "$BADGING" | grep -q "application-debuggable" \
  && { echo "   GAGAL: flag debuggable aktif!"; ok=1; } \
  || echo "   non-debuggable: OK"

if [[ -f "$APK.sha256" ]]; then
  echo "== sha256 =="
  sha256sum -c "$APK.sha256" || ok=1
fi

echo "== aset web panel di dalam APK =="
ZIP_LIST="$(unzip -l "$APK")"
for entry in "assets/web/index.html" "assets/web/styles.css" "assets/web/app.js"; do
  printf '%s\n' "$ZIP_LIST" | grep -qF "$entry" \
    && echo "   $entry: ada" \
    || { echo "   $entry: TIDAK ADA"; ok=1; }
done

echo "== ukuran total =="
ls -lh "$APK"
exit $ok
