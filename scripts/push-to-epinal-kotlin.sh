#!/usr/bin/env bash
# Pousse l'historique de la branche kotlin-app vers le dépôt dédié
# elfred434/Epinal-Kotlin (nécessite un jeton avec Contents: write sur ce
# dépôt : ajoutez-le à la sélection du jeton fine-grained, ou utilisez un
# jeton classique).
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -z "${GITHUB_TOKEN:-}" ]; then
  if [ -f "$HOME/uploads/Clé Epub-2.txt" ]; then
    GITHUB_TOKEN=$(cat "$HOME/uploads/Clé Epub-2.txt")
  else
    echo "Définissez GITHUB_TOKEN (accès Contents: write sur Epinal-Kotlin)." >&2
    exit 1
  fi
fi

git remote remove epinal-kotlin 2>/dev/null || true
git remote add epinal-kotlin "https://x-access-token:${GITHUB_TOKEN}@github.com/elfred434/Epinal-Kotlin.git"
git fetch epinal-kotlin main 2>/dev/null || true

# Création du main du dépôt dédié à partir de l'historique local si vide.
if ! git rev-parse --verify epinal-kotlin/main >/dev/null 2>&1; then
  git push epinal-kotlin kotlin-app:main
else
  git push epinal-kotlin kotlin-app:main --force-with-lease
fi

echo "Poussé. Pour le canal de mises à jour, dans app/build.gradle.kts :"
echo '  buildConfigField("String", "UPDATE_REPO_NAME", "\\"Epinal-Kotlin\\"")'
echo '  buildConfigField("String", "UPDATE_TAG_PREFIX", "\\"kotlin-v\\"")'
echo "puis : git push origin kotlin-app"
