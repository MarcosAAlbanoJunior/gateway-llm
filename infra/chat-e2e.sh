#!/usr/bin/env bash
# Ponta a ponta do chat pelo BFF: faz o login OIDC como um browser faria (formulário do Keycloak),
# pergunta em POST /api/chat e imprime o stream SSE conforme chega.
# Uso, da raiz do repo, com o compose, o ai-core e o BFF de pé:
#   infra/chat-e2e.sh [analista|gestor] ["pergunta"]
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
pergunta=${2:-"Em uma frase, o que é um gateway de LLM?"}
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

# 5. Pergunta; -N imprime os eventos conforme chegam.
curl -sS -N -b "$bff_jar" -H 'Content-Type: application/json' \
  --data "$(printf '{"question":"%s"}' "$pergunta")" "$BFF/api/chat"
echo
