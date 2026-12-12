#!/usr/bin/env sh
# Vérifie l'APK de transition du canal test AVANT toute publication :
# signature (même certificat que la version test publiée), identifiant,
# versionCode et versionName. Ne publie rien.
# Usage : scripts/verify-test-upgrade-apk.sh <apk> <versionCode attendu>
set -eu

APK="${1:?usage : verify-test-upgrade-apk.sh <apk> <versionCode>}"
EXPECTED_CODE="${2:?usage : verify-test-upgrade-apk.sh <apk> <versionCode>}"
EXPECTED_PACKAGE="com.epinal.reader.romanstest"
EXPECTED_SHA256="ad9d5393558f86eff35202c52a65d21aab2eaf95c6a353fd60e18fef665395a1"
MIN_CODE=7

fail() { echo "ÉCHEC : $1" >&2; exit 1; }

[ -f "$APK" ] || fail "APK introuvable : $APK"
command -v apksigner >/dev/null 2>&1 || fail "apksigner absent du PATH"

CERTS=$(apksigner verify --print-certs "$APK") || fail "vérification de signature échouée"
printf '%s\n' "$CERTS" | grep -F "SHA-256 digest: $EXPECTED_SHA256" >/dev/null ||
  fail "certificat différent de la version test publiée (SHA-256 $EXPECTED_SHA256)"

# aapt ou aapt2, selon ce qui est disponible.
if command -v aapt >/dev/null 2>&1; then
  AAPT=aapt
elif command -v aapt2 >/dev/null 2>&1; then
  AAPT=aapt2
elif [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/build-tools" ]; then
  AAPT=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 2>/dev/null | tail -1)
  [ -n "$AAPT" ] || fail "aapt/aapt2 introuvable"
else
  fail "aapt/aapt2 introuvable (PATH ou ANDROID_HOME/build-tools)"
fi

BADGING=$("$AAPT" dump badging "$APK" | sed -n '1,5p')
printf '%s\n' "$BADGING" | grep -F "package: name='$EXPECTED_PACKAGE'" >/dev/null ||
  fail "identifiant différent de $EXPECTED_PACKAGE"

CODE=$(printf '%s\n' "$BADGING" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)
NAME=$(printf '%s\n' "$BADGING" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -1)
[ "$CODE" = "$EXPECTED_CODE" ] || fail "versionCode $CODE ≠ $EXPECTED_CODE"
[ "$EXPECTED_CODE" -ge "$MIN_CODE" ] || fail "versionCode $EXPECTED_CODE < $MIN_CODE (epinal-test-v6 est publié)"
[ "$NAME" = "0.0.$EXPECTED_CODE-kotlin-test" ] || fail "versionName inattendu : $NAME"

echo "Vérifications OK : $APK"
echo "  package     : $EXPECTED_PACKAGE"
echo "  versionCode : $CODE"
echo "  versionName : $NAME"
echo "  signature   : SHA-256 $EXPECTED_SHA256"
echo "Rappel : aucune publication tant que la validation et la décision de publication ne sont pas faites."
echo "Rappel : vérifier qu'aucun tag epinal-test-v$EXPECTED_CODE (ou supérieur) n'existe déjà."
