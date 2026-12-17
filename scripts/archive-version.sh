#!/usr/bin/env bash
set -euo pipefail
VER="${1:-}"
if [ -z "$VER" ]; then
  echo "Uso: bash scripts/archive-version.sh <versao> (ex.: v1.1.0)"
  exit 1
fi
ROOT="/home/angelo/AEGIS-RPG"
STAMP="$(date +%Y-%m-%d_%H-%M)"
DEST="$ROOT/Versoes-Anteriores/${VER}_${STAMP}"
mkdir -p "$DEST"
for sub in Windows Android Linux; do
  if [ -d "$ROOT/$sub" ]; then
    cp -a "$ROOT/$sub" "$DEST/"
  fi
done
cp -a /home/angelo/Apps/aegis-rpg/src/index.html "$DEST/index.html"
echo "Versão arquivada em: $DEST"
