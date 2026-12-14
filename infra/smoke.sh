#!/usr/bin/env bash
# Smoke test: confere cada peça do docker compose já de pé.
# Uso, da raiz do repo:
#   docker compose -f infra/docker-compose.yml up -d --wait && infra/smoke.sh
# Sai com 0 se tudo passar; senão, diz o que falhou e sai com 1.
# Requer curl, jq, openssl e docker.

set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 1

if [[ ! -f .env ]]; then
  echo "falta o .env na raiz: cp .env.example .env" >&2
  exit 1
fi
set -a
# shellcheck disable=SC1091
. ./.env
set +a

if grep -qE '^[A-Z0-9_]+=.*troque-me' .env; then
  echo "o .env ainda tem valores \"troque-me\"; troque antes de subir:" >&2
  grep -E '^[A-Z0-9_]+=.*troque-me' .env | cut -d= -f1 >&2
  exit 1
fi

COMPOSE=(docker compose -f infra/docker-compose.yml)
LITELLM=http://localhost:4000
KEYCLOAK=http://localhost:8080
BFF=http://localhost:3000
AI_CORE=http://localhost:8090
GRAFANA=http://localhost:3001
TEMPO_API="$GRAFANA/api/datasources/proxy/uid/tempo/api"
# O Tempo leva uns 30 s para tornar um trace pesquisável.
ESPERA_TEMPO_S=${ESPERA_TEMPO_S:-90}

falhas=()

passou() { printf '  ok    %s\n' "$1"; }
falhou() { printf '  FALHA %s: %s\n' "$1" "$2"; falhas+=("$1"); }

grafana() { curl -s -u "admin:$GRAFANA_ADMIN_PASSWORD" "$@"; }

# Espera o trace de uma chamada ao LiteLLM ficar completo e devolve o JSON dele; vazio se não
# completar no prazo. Os spans chegam ao Tempo em lotes, e ler o trace pela metade esconderia um
# vazamento: só aceita depois que o span litellm_request (o que leva os atributos gen_ai.*)
# chegou e a contagem de spans ficou igual em duas leituras seguidas.
esperar_trace_litellm() {
  local id=$1 fim=$((SECONDS + ESPERA_TEMPO_S)) t n anterior=-1
  while ((SECONDS < fim)); do
    t=$(grafana "$TEMPO_API/traces/$id")
    if jq -e '[.. | objects | select(has("spanId")) | .name] | index("litellm_request")' <<<"$t" >/dev/null 2>&1; then
      n=$(jq '[.. | objects | select(has("spanId"))] | length' <<<"$t")
      if [[ $n == "$anterior" ]]; then
        printf '%s' "$t"
        return 0
      fi
      anterior=$n
    fi
    sleep 3
  done
  return 1
}

novo_trace_id() { openssl rand -hex 16; }
novo_span_id() { openssl rand -hex 8; }

echo "smoke test"

# 1. Chat pelo LiteLLM
resposta=$(curl -s "$LITELLM/v1/chat/completions" \
  -H "Authorization: Bearer $LITELLM_MASTER_KEY" -H 'Content-Type: application/json' \
  -d '{"model":"chat","messages":[{"role":"user","content":"diga oi"}]}' |
  jq -r '.choices[0].message.content // empty' 2>/dev/null)
if [[ -n $resposta ]]; then passou "chat no LiteLLM"; else falhou "chat no LiteLLM" "sem resposta do modelo"; fi

# 2. Embeddings pelo LiteLLM
dimensao=$(curl -s "$LITELLM/v1/embeddings" \
  -H "Authorization: Bearer $LITELLM_MASTER_KEY" -H 'Content-Type: application/json' \
  -d '{"model":"embedding","input":"teste"}' | jq '.data[0].embedding | length' 2>/dev/null)
if [[ ${dimensao:-0} -gt 0 ]]; then
  passou "embeddings no LiteLLM (dimensão $dimensao)"
else
  falhou "embeddings no LiteLLM" "sem vetor"
fi

# 2b. Chaves virtuais (ADR-0014): a do analista responde, uma inexistente recebe 401, e o
# registro de gasto no banco do LiteLLM não guarda o conteúdo do prompt (ADR-0015).
spend_logs() {
  "${COMPOSE[@]}" exec -T postgres psql -U litellm -d litellm -Atc "$1" 2>/dev/null | tail -1
}
antes=$(spend_logs 'SELECT count(*) FROM "LiteLLM_SpendLogs";')
marcador_chave="MARCADOR-$(openssl rand -hex 16)"
status=$(curl -s -o /dev/null -w '%{http_code}' "$LITELLM/v1/chat/completions" \
  -H "Authorization: Bearer $LITELLM_KEY_ANALISTA" -H 'Content-Type: application/json' \
  -d "{\"model\":\"chat\",\"messages\":[{\"role\":\"user\",\"content\":\"repita: $marcador_chave\"}]}")
if [[ $status == 200 ]]; then passou "chat com a chave virtual analista"; else falhou "chat com a chave virtual analista" "HTTP $status"; fi
status=$(curl -s -o /dev/null -w '%{http_code}' "$LITELLM/v1/chat/completions" \
  -H "Authorization: Bearer sk-chave-inexistente" -H 'Content-Type: application/json' \
  -d '{"model":"chat","messages":[{"role":"user","content":"oi"}]}')
if [[ $status == 401 ]]; then passou "chave inexistente recusada"; else falhou "chave inexistente recusada" "HTTP $status"; fi
# O LiteLLM grava o gasto em lote; espera a linha da chamada acima aparecer.
gravou=0 fim=$((SECONDS + 60))
while ((SECONDS < fim)); do
  if [[ $(spend_logs 'SELECT count(*) FROM "LiteLLM_SpendLogs";') -gt ${antes:-0} ]]; then gravou=1; break; fi
  sleep 3
done
if ((!gravou)); then
  falhou "registro de gasto sem conteúdo" "a chamada não apareceu em LiteLLM_SpendLogs em 60s"
elif [[ $(spend_logs "SELECT count(*) FROM \"LiteLLM_SpendLogs\" t WHERE row_to_json(t)::text LIKE '%$marcador_chave%';") != 0 ]]; then
  falhou "registro de gasto sem conteúdo" "o marcador do prompt aparece em LiteLLM_SpendLogs"
else
  passou "registro de gasto sem conteúdo de mensagem"
fi

# 3. pgvector no banco aicore, com o usuário aicore
versao=$("${COMPOSE[@]}" exec -T postgres psql -U aicore -d aicore -Atc \
  "CREATE EXTENSION IF NOT EXISTS vector; SELECT extversion FROM pg_extension WHERE extname='vector';" 2>/dev/null | tail -1)
if [[ -n $versao ]]; then passou "pgvector no aicore (vector $versao)"; else falhou "pgvector no aicore" "extensão indisponível"; fi

# 4. Discovery do OIDC do realm
issuer=$(curl -sf "$KEYCLOAK/realms/gateway-llm/.well-known/openid-configuration" | jq -r '.issuer // empty' 2>/dev/null)
if [[ $issuer == */realms/gateway-llm ]]; then passou "discovery do Keycloak"; else falhou "discovery do Keycloak" "issuer ausente"; fi

# 5. Span de teste no Tempo, enviado ao Collector com telemetrygen
servico="fase0-smoke-$(openssl rand -hex 4)"
rede=$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}}{{end}}' \
  "$("${COMPOSE[@]}" ps -q otel-collector)" 2>/dev/null)
if [[ -z $rede ]]; then
  falhou "span de teste no Tempo" "Collector não está de pé"
elif ! docker run --rm --network "$rede" \
  ghcr.io/open-telemetry/opentelemetry-collector-contrib/telemetrygen:v0.167.0 \
  traces --otlp-endpoint otel-collector:4317 --otlp-insecure --traces 1 --service "$servico" >/dev/null 2>&1; then
  falhou "span de teste no Tempo" "telemetrygen não enviou o span"
else
  achou=0 fim=$((SECONDS + ESPERA_TEMPO_S))
  while ((SECONDS < fim)); do
    n=$(grafana "$TEMPO_API/search" --get --data-urlencode "tags=service.name=$servico" | jq '.traces | length' 2>/dev/null)
    if [[ ${n:-0} -gt 0 ]]; then achou=1; break; fi
    sleep 3
  done
  if ((achou)); then passou "span de teste no Tempo"; else falhou "span de teste no Tempo" "$servico não apareceu em ${ESPERA_TEMPO_S}s"; fi
fi

# 6. Trace do LiteLLM no Tempo, sem o conteúdo das mensagens.
# O traceparent fixa o trace id; o marcador vai no prompt e não pode aparecer no trace.
marcador="MARCADOR-$(openssl rand -hex 16)"
trace_id=$(novo_trace_id)
curl -s -o /dev/null "$LITELLM/v1/chat/completions" \
  -H "Authorization: Bearer $LITELLM_MASTER_KEY" -H 'Content-Type: application/json' \
  -H "traceparent: 00-$trace_id-$(novo_span_id)-01" \
  -d "{\"model\":\"chat\",\"messages\":[{\"role\":\"user\",\"content\":\"repita: $marcador\"}]}"
if ! trace=$(esperar_trace_litellm "$trace_id"); then
  falhou "trace do LiteLLM no Tempo" "trace $trace_id não ficou completo em ${ESPERA_TEMPO_S}s"
elif grep -q "$marcador" <<<"$trace"; then
  falhou "trace do LiteLLM sem conteúdo" "o marcador do prompt aparece no trace $trace_id"
else
  passou "trace do LiteLLM no Tempo, sem conteúdo de mensagem"
fi

# 7. BFF e ai-core (Fase 1): de pé, recusando quem não tem sessão ou token.
status=$(curl -s -o /dev/null -w '%{http_code}' "$BFF/")
if [[ $status == 200 ]]; then passou "web servido pelo BFF"; else falhou "web servido pelo BFF" "HTTP $status em /"; fi
status=$(curl -s -o /dev/null -w '%{http_code}' "$BFF/api/me")
if [[ $status == 401 ]]; then passou "BFF recusa /api sem sessão"; else falhou "BFF recusa /api sem sessão" "HTTP $status em /api/me"; fi
status=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$AI_CORE/chat" -H 'Content-Type: application/json' -d '{"question":"oi"}')
if [[ $status == 401 ]]; then passou "ai-core recusa /chat sem token"; else falhou "ai-core recusa /chat sem token" "HTTP $status"; fi

# 8. Ponta a ponta: login do analista no Keycloak, pergunta pelo BFF e evento final no stream.
if saida=$(infra/chat-e2e.sh analista "Responda apenas: ok" 2>&1) && grep -q '^event: *final' <<<"$saida"; then
  passou "login e chat do analista pelo BFF"
else
  falhou "login e chat do analista pelo BFF" "$(tail -1 <<<"$saida")"
fi

if ((${#falhas[@]})); then
  printf '\n%d verificação(ões) falharam: %s\n' "${#falhas[@]}" "$(IFS=,; echo "${falhas[*]}")"
  exit 1
fi
echo
echo "Tudo certo."
