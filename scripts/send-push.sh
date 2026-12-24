#!/usr/bin/env bash
# Dispara uma notificação push instantânea via Firebase Cloud Messaging (FCM HTTP v1)
# para todos os dispositivos Android inscritos no tópico "all_players" (ou tópico customizado).
#
# Uso:
#   bash scripts/send-push.sh "🎄 FELIZ NATAL!" "Papai Noel chegou adiantado esse ano e temos atualizações novas para você!" [targetTab] [topic]
#
# Requisito (1 única vez):
#   No Firebase Console -> Configurações do projeto -> Contas de serviço -> Gerar nova chave privada
#   Salve o arquivo JSON em: ~/.config/aegis-deploy/firebase-service-account.json (chmod 600)
set -euo pipefail

TITLE="${1:-}"
BODY="${2:-}"
TARGET_TAB="${3:-tree}"
TOPIC="${4:-all_players}"
SA_FILE="$HOME/.config/aegis-deploy/firebase-service-account.json"

if [ -z "$TITLE" ] || [ -z "$BODY" ]; then
  echo "Uso: bash scripts/send-push.sh \"<titulo>\" \"<mensagem>\" [targetTab] [topic]"
  exit 1
fi

if [ ! -f "$SA_FILE" ]; then
  echo "Chave de serviço não encontrada em $SA_FILE"
  echo "Você também pode enviar direto pelo Firebase Console -> Messaging -> Nova Campanha -> Tópico: $TOPIC"
  exit 1
fi

python3 - "$SA_FILE" "$TITLE" "$BODY" "$TARGET_TAB" "$TOPIC" <<'PY'
import base64, json, subprocess, sys, time, urllib.request, urllib.parse

sa_path, title, body, target_tab, topic = sys.argv[1:6]
sa = json.load(open(sa_path))
project_id = sa["project_id"]
client_email = sa["client_email"]
private_key = sa["private_key"]
token_uri = sa.get("token_uri", "https://oauth2.googleapis.com/token")

def b64url(b):
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()

now = int(time.time())
header = b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
claim = b64url(json.dumps({
    "iss": client_email,
    "scope": "https://www.googleapis.com/auth/firebase.messaging",
    "aud": token_uri,
    "iat": now,
    "exp": now + 3600
}).encode())
signing_input = f"{header}.{claim}".encode()

# Sign via temp key file securely in /tmp with 0600
import os, tempfile
fd, kf = tempfile.mkstemp(prefix="aegis-fcm-", suffix=".pem")
try:
    os.chmod(kf, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(private_key)
    sig = subprocess.check_output(["openssl", "dgst", "-sha256", "-sign", kf], input=signing_input)
finally:
    try: os.remove(kf)
    except OSError: pass

jwt = f"{header}.{claim}.{b64url(sig)}"
form = urllib.parse.urlencode({
    "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
    "assertion": jwt
}).encode()
req = urllib.request.Request(token_uri, data=form, method="POST")
tok_resp = json.loads(urllib.request.urlopen(req).read().decode())
access_token = tok_resp["access_token"]

fcm_url = f"https://fcm.googleapis.com/v1/projects/{project_id}/messages:send"
payload = json.dumps({
    "message": {
        "topic": topic,
        "notification": {"title": title, "body": body},
        "data": {"title": title, "body": body, "targetTab": target_tab, "owlMood": "celebrate"},
        "android": {
            "priority": "HIGH",
            "notification": {"channel_id": "aegis_updates", "sound": "default"}
        }
    }
}).encode()
fcm_req = urllib.request.Request(
    fcm_url,
    data=payload,
    headers={
        "Authorization": f"Bearer {access_token}",
        "Content-Type": "application/json; charset=utf-8"
    },
    method="POST"
)
resp = urllib.request.urlopen(fcm_req).read().decode()
print("🚀 Push enviado com sucesso:", resp)
PY
