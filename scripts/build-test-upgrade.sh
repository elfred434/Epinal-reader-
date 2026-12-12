#!/usr/bin/env sh
# Construit, signe et vérifie l'APK de transition du canal test.
# Ne publie rien : la publication reste une décision explicite, voir
# kotlin-android/MISE-A-JOUR-TEST.md.
#
# Usage :
#   EPINAL_TEST_KEYSTORE=/chemin/keystore.jks \
#   EPINAL_TEST_KEYSTORE_PASSWORD=... \
#   [EPINAL_TEST_KEY_ALIAS=...] \
#   scripts/build-test-upgrade.sh <versionCode>
#
# <versionCode> doit être >= 7 et strictement supérieur à toute version test
# publiée (epinal-test-v6 = 6). La clé privée ne doit jamais être dans le dépôt.
set -eu

N="${1:?usage : build-test-upgrade.sh <versionCode> (>= 7)}"
[ "$N" -ge 7 ] 2>/dev/null || { echo "ÉCHEC : versionCode $N < 7" >&2; exit 1; }
KEYSTORE="${EPINAL_TEST_KEYSTORE:?définir EPINAL_TEST_KEYSTORE (keystore de la version test)}"
PASSWORD="${EPINAL_TEST_KEYSTORE_PASSWORD:?définir EPINAL_TEST_KEYSTORE_PASSWORD}"
ALIAS="${EPINAL_TEST_KEY_ALIAS:-}"

REPO=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
UNSIGNED="$REPO/kotlin-android/app/build/outputs/apk/release/app-release-unsigned.apk"
SIGNED="$REPO/kotlin-android/app/build/outputs/apk/release/Epinal-Romans-Test-$N.apk"

cd "$REPO/kotlin-android"
if [ -x ./gradlew ]; then GRADLE=./gradlew; else GRADLE=gradle; fi
"$GRADLE" --no-daemon :app:assembleRelease -PepinalTestUpgrade="$N"
[ -f "$UNSIGNED" ] || { echo "ÉCHEC : APK non signé absent : $UNSIGNED" >&2; exit 1; }

if [ -n "$ALIAS" ]; then
  apksigner sign --ks "$KEYSTORE" --ks-key-alias "$ALIAS" \
    --ks-pass env:EPINAL_TEST_KEYSTORE_PASSWORD --out "$SIGNED" "$UNSIGNED"
else
  apksigner sign --ks "$KEYSTORE" \
    --ks-pass env:EPINAL_TEST_KEYSTORE_PASSWORD --out "$SIGNED" "$UNSIGNED"
fi
export EPINAL_TEST_KEYSTORE_PASSWORD
"$REPO/scripts/verify-test-upgrade-apk.sh" "$SIGNED" "$N"

echo "APK de transition prêt : $SIGNED"
echo "Publication NON effectuée — voir MISE-A-JOUR-TEST.md (validation et décision requises)."
