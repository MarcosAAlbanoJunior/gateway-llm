#!/usr/bin/env bash
# Ponta a ponta pelo BFF: faz o login OIDC como um browser faria (formulário do Keycloak) e então
# pergunta em POST /api/chat, imprimindo o stream SSE conforme chega, ou envia um documento em
# POST /api/documents, imprimindo a resposta.
# Uso, da raiz do repo, com o compose, o ai-core e o BFF de pé:
#   infra/chat-e2e.sh [analista|gestor] ["pergunta"]
#   infra/chat-e2e.sh analista|gestor "pergunta" --depois "pergunta anterior" "resposta anterior"
#   infra/chat-e2e.sh analista|gestor --upload <arquivo> <publico|analistas|gestores> ["título"]
# O upload sai com 1 se o BFF responder com erro (ex.: 403 para grupo fora do alcance, 413 acima de
# UPLOAD_MAX_BYTES, 415 para tipo fora de texto, PDF e DOCX).
# Fluxo do RAG à mão (o infra/smoke.sh refaz o mesmo sozinho):
#   infra/chat-e2e.sh gestor --upload doc.pdf gestores "Bônus 2027"
#   infra/chat-e2e.sh gestor "Qual a meta de bônus de 2027?"    # o final traz o doc em sources
#   infra/chat-e2e.sh analista "Qual a meta de bônus de 2027?"  # sem o doc; sem fontes, answeredWithoutModel
# A senha vem do .env (KC_ANALISTA_PASSWORD ou KC_GESTOR_PASSWORD). Requer curl.
# BFF_COOKIES=<arquivo> guarda o cookie da sessão do BFF nesse arquivo, para reusar depois com
# curl -b <arquivo> (ex.: /api/me, /api/auth/logout).

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
set -a
# shellcheck disable=SC1091
. "$ROOT/.env"
set +a

usuario=${1:-analista}
if [[ ${2:-} == --upload ]]; then
  arquivo=${3:?informe o arquivo do upload}
  grupo=${4:?informe o grupo: publico, analistas ou gestores}
  titulo=${5:-}
  [[ -r $arquivo ]] || { echo "arquivo ilegível: $arquivo" >&2; exit 2; }
else
  arquivo=
  pergunta=${2:-"Em uma frase, o que é um gateway de LLM?"}
  anterior= resposta_anterior=
  if [[ ${3:-} == --depois ]]; then
    anterior=${4:?informe a pergunta anterior}
    resposta_anterior=${5:?informe a resposta anterior}
  fi
fi
case $usuario in
  analista) senha=$KC_ANALISTA_PASSWORD ;;
  gestor) senha=$KC_GESTOR_PASSWORD ;;
  *) echo "usuário desconhecido: $usuario" >&2; exit 2 ;;
esac
BFF=${BFF_URL:-http://localhost:3000}

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
bff_jar=${BFF_COOKIES:-$tmp/bff} kc_jar=$tmp/kc

# 1. O BFF inicia o login e redireciona ao Keycloak.
url_kc=$(curl -sS -c "$bff_jar" -b "$bff_jar" -o /dev/null -w '%{redirect_url}' "$BFF/api/auth/login")
[[ -n $url_kc ]] || { echo "o BFF não redirecionou ao Keycloak" >&2; exit 1; }

# 2. A tela de login do Keycloak, de onde sai a URL do formulário.
acao=$(curl -sS -c "$kc_jar" -b "$kc_jar" "$url_kc" |
  sed -n 's/.*id="kc-form-login"[^>]*action="\([^"]*\)".*/\1/p' | head -1 | sed 's/&amp;/\&/g')
[[ -n $acao ]] || { echo "formulário de login do Keycloak não encontrado" >&2; exit 1; }

# 3. Credenciais; o Keycloak devolve o redirect para o callback do BFF.
callback=$(curl -sS -c "$kc_jar" -b "$kc_jar" -o /dev/null -w '%{redirect_url}' \
  --data-urlencode "username=$usuario" --data-urlencode "password=$senha" "$acao")
[[ $callback == "$BFF/api/auth/callback"* ]] || { echo "login recusado (redirect: ${callback:-nenhum})" >&2; exit 1; }

# 4. O callback do BFF troca o código pelos tokens e abre a sessão.
destino=$(curl -sS -c "$bff_jar" -b "$bff_jar" -o /dev/null -w '%{redirect_url}' "$callback")
[[ $destino == "$BFF/" ]] || { echo "callback do BFF falhou (redirect: ${destino:-nenhum})" >&2; exit 1; }
echo "login como $usuario: ok" >&2

# 5a. Upload: o grupo e o título vão como texto (--form-string), o arquivo como anexo.
if [[ -n $arquivo ]]; then
  campos=(-F "file=@$arquivo" --form-string "accessGroup=$grupo")
  [[ -n $titulo ]] && campos+=(--form-string "title=$titulo")
  status=$(curl -sS -b "$bff_jar" -o "$tmp/resposta" -w '%{http_code}' "${campos[@]}" "$BFF/api/documents")
  cat "$tmp/resposta"; echo
  echo "upload: HTTP $status" >&2
  [[ $status == 2* ]] || exit 1
  exit 0
fi

# 5b. Pergunta; -N imprime os eventos conforme chegam. A pergunta vira string JSON (aspas e \ escapadas).
json_string() {
  local s=${1//\\/\\\\}
  s=${s//\"/\\\"}
  s=${s//$'\n'/\\n}
  printf '"%s"' "$s"
}
conversa=
[[ -n $anterior ]] &&
  conversa=",\"history\":[{\"question\":$(json_string "$anterior"),\"answer\":$(json_string "$resposta_anterior")}]"
curl -sS -N -b "$bff_jar" -H 'Content-Type: application/json' \
  --data "{\"question\":$(json_string "$pergunta")$conversa}" "$BFF/api/chat"
echo
