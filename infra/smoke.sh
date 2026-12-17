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

# Com OLLAMA_RUNTIME=nvidia, o modelo que acabou de responder tem de estar na GPU, ao menos em parte. Sem a
# placa visível, o Ollama cai para a CPU sem avisar.
if [[ ${OLLAMA_RUNTIME:-runc} == nvidia ]]; then
  processador=$("${COMPOSE[@]}" exec -T ollama ollama ps </dev/null 2>/dev/null | grep -F "$CHAT_MODEL")
  if grep -q 'GPU' <<<"$processador"; then passou "Ollama na GPU"; else falhou "Ollama na GPU" "${processador:-$CHAT_MODEL não está carregado}"; fi
fi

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

# 9. Tracer da Fase 2: o gestor envia um documento para gestores e o encontra; o analista não o vê
# nem grava em gestores; o CPF do documento não chega ao banco (ADR-0005, ADR-0011, ADR-0015).
# O nome do projeto e a senha (o marcador) são palavras sorteadas: o nome, que vai na pergunta, separa o documento
# dos de execuções anteriores (um sufixo hexadecimal quase não muda o vetor). O CPF é válido e novo a cada execução.
PALAVRAS=(girassol trombeta cobalto veleiro pimenta granito coruja lanterna marfim tambor cerrado
  orvalho sardinha bigorna farol canela mosaico jangada quartzo violino abacaxi caravela ferrugem
  gaivota hortela jabuti lavanda mandacaru nogueira pandeiro quindim restinga tucano urtiga vagalume
  zabumba)
sortear_palavras() {
  local r=() _
  for _ in 1 2 3 4; do r+=("${PALAVRAS[RANDOM % ${#PALAVRAS[@]}]}"); done
  echo "${r[*]}"
}
cpf_valido() {
  local d=() i s dv
  for i in {0..8}; do d+=($((RANDOM % 10))); done
  for n in 10 11; do
    s=0
    for ((i = 0; i < n - 1; i++)); do s=$((s + d[i] * (n - i))); done
    dv=$((s * 10 % 11 % 10))
    d+=("$dv")
  done
  printf '%d%d%d.%d%d%d.%d%d%d-%d%d' "${d[@]}"
}
# Evento final do SSE que o chat-e2e imprimiu; vazio se não houver.
evento_final() { grep '^data' <<<"$1" | tail -1 | sed 's/^data: *//'; }
aicore_sql() { "${COMPOSE[@]}" exec -T postgres psql -U aicore -d aicore -Atc "$1" 2>/dev/null | tail -1; }

# Não há exclusão pela API (ADR-0011): apaga o documento direto no banco, também se o smoke for
# interrompido. Acumulados em gestores, os documentos de teste tomariam o lugar dos reais nas fontes.
documento=
tmp_fase2=$(mktemp -d)
limpar_fase2() {
  rm -rf "$tmp_fase2"
  [[ -n $documento ]] || return 0
  "${COMPOSE[@]}" exec -T postgres psql -U aicore -d aicore -qc \
    "DELETE FROM vector_store WHERE metadata->>'document_id' = '$documento';" >/dev/null 2>&1 ||
    echo "aviso: o documento de teste $documento ficou no banco" >&2
}
trap limpar_fase2 EXIT
marcador=$(sortear_palavras)
cpf=$(cpf_valido)
projeto=$(sortear_palavras | cut -d' ' -f1,2)
# Sem o marcador: com a resposta já na pergunta, o modelo às vezes a recusava (5 de 20).
pergunta_fase2="Qual a senha do cofre do projeto $projeto?"
printf 'Senha do cofre do projeto %s: %s. CPF do responsável: %s.\n' "$projeto" "$marcador" "$cpf" >"$tmp_fase2/cofre.txt"
saida=$(infra/chat-e2e.sh gestor --upload "$tmp_fase2/cofre.txt" gestores "smoke: cofre" 2>&1)
documento=$(grep '^{' <<<"$saida" | jq -r '.documentId // empty' 2>/dev/null)
if [[ -z $documento ]]; then
  falhou "upload do gestor para gestores" "$(tail -1 <<<"$saida")"
else
  passou "upload do gestor para gestores"
  final=$(evento_final "$(infra/chat-e2e.sh gestor "$pergunta_fase2" 2>&1)")
  if jq -e --arg d "$documento" 'any(.sources[]; .documentId == $d)' <<<"$final" >/dev/null 2>&1; then
    passou "gestor encontra o documento nas fontes"
  else
    falhou "gestor encontra o documento nas fontes" "o documento $documento não veio em sources"
  fi
  final=$(evento_final "$(infra/chat-e2e.sh analista "$pergunta_fase2" 2>&1)")
  if [[ -z $final ]]; then
    falhou "analista não vê o documento de gestores" "sem evento final"
  elif jq -e --arg d "$documento" 'any(.sources[]; .documentId == $d)' <<<"$final" >/dev/null; then
    falhou "analista não vê o documento de gestores" "o documento $documento veio em sources"
  elif jq -e '.origin != "not_found" and .origin != "general"' <<<"$final" >/dev/null; then
    falhou "analista não vê o documento de gestores" "origin: $(jq -r '.origin // "ausente"' <<<"$final"), e a resposta não pode vir de documentos"
  else
    passou "analista não vê o documento de gestores"
  fi
  # ADR-0023: pergunta geral é respondida pelo modelo, sem fontes e com a origem.
  final=$(evento_final "$(infra/chat-e2e.sh analista "qual a capital da Austrália?" 2>&1)")
  if jq -e '.origin == "general" and .answeredWithoutModel == false and (.sources | length) == 0' <<<"$final" >/dev/null 2>&1; then
    passou "pergunta geral respondida sem fontes"
  elif [[ $CHAT_MODEL == llama3.2:1b ]] && jq -e '.origin == "not_found"' <<<"$final" >/dev/null 2>&1; then
    passou "pergunta geral sem resposta, limite conhecido do $CHAT_MODEL (README)"
  else
    falhou "pergunta geral respondida sem fontes" "origin: $(jq -r '.origin // "ausente"' <<<"$final" 2>/dev/null)"
  fi
  # ADR-0024: sem resposta nos documentos, indica o RH, sem fontes e sem número que o usuário não escreveu.
  saida=$(infra/chat-e2e.sh analista "quando sai o décimo terceiro?" 2>&1)
  final=$(evento_final "$saida")
  resposta=$(grep '^data' <<<"$saida" | sed 's/^data: *//' | jq -rj '.text // empty' 2>/dev/null)
  if ! jq -e '.origin == "not_found" and (.sources | length) == 0' <<<"$final" >/dev/null 2>&1; then
    falhou "pergunta da empresa sem resposta nos documentos" "origin: $(jq -r '.origin // "ausente"' <<<"$final" 2>/dev/null)"
  elif [[ $resposta != *RH* || $resposta =~ [0-9] ]]; then
    falhou "pergunta da empresa sem resposta nos documentos" "a resposta não indica o RH ou traz um número"
  else
    passou "pergunta da empresa sem resposta nos documentos indica o RH"
  fi
  # Pergunta de continuação: a conversa vai ao modelo, mas não ao trace (ADR-0019, ADR-0021).
  final=$(evento_final "$(infra/chat-e2e.sh gestor "e qual é ela?" --depois "$pergunta_fase2" "É $marcador [1]." 2>&1)")
  trace_id=$(jq -r 'select(has("subject")) | .traceId // empty' <<<"$final" 2>/dev/null)
  if [[ -z $trace_id ]]; then
    falhou "pergunta de continuação" "sem evento final com subject"
  elif ! trace=$(esperar_trace_litellm "$trace_id"); then
    falhou "pergunta de continuação" "trace $trace_id não ficou completo em ${ESPERA_TEMPO_S}s"
  elif grep -q "$marcador" <<<"$trace"; then
    falhou "pergunta de continuação sem conteúdo no trace" "a conversa aparece no trace $trace_id"
  else
    passou "pergunta de continuação, sem a conversa no trace"
  fi
  # ADR-0015: o banco guarda o texto mascarado. Procura o CPF com e sem pontuação.
  digitos=${cpf//[.-]/}
  em_claro=$(aicore_sql "SELECT count(*) FROM vector_store WHERE content LIKE '%$cpf%' OR content LIKE '%$digitos%';")
  mascarado=$(aicore_sql "SELECT count(*) FROM vector_store WHERE metadata->>'document_id' = '$documento' AND content LIKE '%[CPF_1]%';")
  if [[ $em_claro != 0 ]]; then
    falhou "CPF mascarado no banco" "o CPF aparece em claro em ${em_claro:-?} trecho(s)"
  elif [[ ${mascarado:-0} -lt 1 ]]; then
    falhou "CPF mascarado no banco" "nenhum trecho do documento tem [CPF_1]"
  else
    passou "CPF mascarado no banco"
  fi
fi
if saida=$(infra/chat-e2e.sh analista --upload "$tmp_fase2/cofre.txt" gestores 2>&1) || ! grep -q 'HTTP 403' <<<"$saida"; then
  falhou "analista não grava em gestores" "$(tail -1 <<<"$saida")"
else
  passou "analista não grava em gestores (403)"
fi
head -c $((UPLOAD_MAX_BYTES + 1)) /dev/zero | tr '\0' 'a' >"$tmp_fase2/grande.txt"
if saida=$(infra/chat-e2e.sh gestor --upload "$tmp_fase2/grande.txt" publico 2>&1) || ! grep -q 'HTTP 413' <<<"$saida"; then
  falhou "upload acima de UPLOAD_MAX_BYTES" "$(tail -1 <<<"$saida")"
else
  passou "upload acima de UPLOAD_MAX_BYTES recusado (413)"
fi

if ((${#falhas[@]})); then
  printf '\n%d verificação(ões) falharam: %s\n' "${#falhas[@]}" "$(IFS=,; echo "${falhas[*]}")"
  exit 1
fi
echo
echo "Tudo certo."
