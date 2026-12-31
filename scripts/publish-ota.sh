#!/usr/bin/env bash
# Publica uma atualização OTA silenciosa (mesma versão MAJOR, ex.: 4.0.1, 4.0.2, 4.1.0)
# em segundos — sem precisar recompilar .apk / .exe / .deb / .pacman!
set -euo pipefail

VER="${1:-}"
NOTES="${2:-Melhorias e correções no Aegis System.}"
if [ -z "$VER" ]; then
  echo "Uso: bash scripts/publish-ota.sh <versao> \"<notas>\""
  exit 1
fi
VER="${VER#v}"
REPO="AngeloGCC/Aegis"
TOKEN_FILE="$HOME/.config/aegis-deploy/github-token"
if [ ! -f "$TOKEN_FILE" ]; then
  echo "Erro: token do GitHub não encontrado em $TOKEN_FILE"
  exit 1
fi
TOKEN="$(cat "$TOKEN_FILE")"
AUTH_B64="$(printf 'x-access-token:%s' "$TOKEN" | base64 -w0)"

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_DIR"
SHA=$(sha256sum src/index.html | awk '{print $1}')
MAJOR="${VER%%.*}"
TMP_DIR=$(mktemp -d /tmp/aegis-ota-pub-XXXXXX)
cp src/index.html "$TMP_DIR/aegis-index.html"
python3 -c "import json,sys; print(json.dumps({
  'version': sys.argv[1],
  'major': int(sys.argv[2]),
  'sha256': sys.argv[3],
  'notes': sys.argv[4],
  'url': f'https://github.com/{sys.argv[5]}/releases/download/v{sys.argv[1]}/aegis-index.html'
}, indent=2, ensure_ascii=False))" "$VER" "$MAJOR" "$SHA" "$NOTES" "$REPO" > "$TMP_DIR/aegis-ota.json"

git tag -f "v$VER"
git -c "http.extraHeader=Authorization: Basic $AUTH_B64" push origin main
git -c "http.extraHeader=Authorization: Basic $AUTH_B64" push origin "v$VER" --force

PAYLOAD=$(python3 -c "import json,sys; print(json.dumps({
  'tag_name': 'v' + sys.argv[1],
  'name': 'Aegis System v' + sys.argv[1],
  'body': sys.argv[2],
  'draft': False,
  'prerelease': False,
  'make_latest': 'true'
}))" "$VER" "$NOTES")

REL_ID=$(curl -sS -X POST \
  -H "Authorization: Bearer $TOKEN" \
  -H "Accept: application/vnd.github+json" \
  -H "Content-Type: application/json" \
  -d "$PAYLOAD" \
  "https://api.github.com/repos/$REPO/releases" | python3 -c "import sys,json; d=json.load(sys.stdin); assert 'id' in d, d; print(d['id'])")

for f in "aegis-index.html:text/html" "aegis-ota.json:application/json"; do
  name="${f%%:*}"
  mime="${f##*:}"
  curl -sS -X POST \
    -H "Authorization: Bearer $TOKEN" \
    -H "Accept: application/vnd.github+json" \
    -H "Content-Type: $mime" \
    --data-binary "@$TMP_DIR/$name" \
    "https://uploads.github.com/repos/$REPO/releases/$REL_ID/assets?name=$name" \
    | python3 -c "import sys,json; d=json.load(sys.stdin); assert d.get('state')=='uploaded', d; print('OK:', d['name'])"
done

# Anexa também o APK mais recente (~3.5 MB) para que players em versões Major antigas (ex.: v4.x)
# consigam atualizar no Android em 1 clique dentro do próprio app sem abrir o GitHub!
APK_LOCAL="$REPO_DIR/../builds-e-midia/Android/AEGIS-App-Android.apk"
if [ ! -f "$APK_LOCAL" ]; then
  APK_LOCAL="/home/angelo/AEGIS-RPG/Android/AEGIS-App-Android.apk"
fi
if [ -f "$APK_LOCAL" ]; then
  curl -sS -X POST \
    -H "Authorization: Bearer $TOKEN" \
    -H "Accept: application/vnd.github+json" \
    -H "Content-Type: application/vnd.android.package-archive" \
    --data-binary "@$APK_LOCAL" \
    "https://uploads.github.com/repos/$REPO/releases/$REL_ID/assets?name=AEGIS-App-Android.apk" \
    | python3 -c "import sys,json; d=json.load(sys.stdin); assert d.get('state')=='uploaded', d; print('OK:', d['name'])"
fi

rm -rf "$TMP_DIR"
echo "🚀 OTA v$VER publicado com sucesso!"
