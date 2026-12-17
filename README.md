# gateway-llm

Plataforma interna de IA em miniatura, para estudo: um assistente com RAG sobre documentos
internos, com toda chamada a modelo passando pelo LiteLLM, login real com Keycloak, acesso por
perfil na busca e OpenTelemetry de ponta a ponta.

- O que o sistema faz e o roteiro por fases: [`docs/SPEC.md`](docs/SPEC.md)
- Desenho da arquitetura, com o que existe e o que vem: [`docs/ARQUITETURA.md`](docs/ARQUITETURA.md)
- Decisões de arquitetura: [`docs/adr/`](docs/adr/README.md)

## Subir o ambiente local

Requer Docker com Compose v2, [mise](https://mise.jdx.dev), `curl`, `jq` e `openssl`.

```sh
mise install                                     # versões fixadas no repo (ADR-0002)
cp .env.example .env                             # depois troque cada "troque-me" (o smoke recusa)
docker compose -f infra/docker-compose.yml up -d --wait
infra/smoke.sh                                   # confere cada serviço; sai com 0 se tudo passar
```

Na primeira subida, o serviço `ollama-init` baixa os modelos de chat e de embedding (cerca de
5,3 GB com os modelos padrão), e o `--wait` só volta depois disso. O Ollama roda em CPU, e o modelo de
chat padrão (`qwen2.5:7b`) demora mais nela; com placa NVIDIA, veja [Usar a GPU](#usar-a-gpu).

Com pouca memória, `CHAT_MODEL=llama3.2:1b` no `.env` funciona para perguntas sobre os documentos, mas não
conversa bem além deles: responde "não encontrei" a quase toda pergunta geral (ADR-0023).

Para derrubar: `docker compose -f infra/docker-compose.yml down`. Os dados ficam nos volumes;
`down -v` apaga tudo, inclusive os modelos baixados.

## Chat (Fase 1)

O `up` também constrói e sobe o ai-core e o BFF (o primeiro build baixa as dependências do Maven e
do npm). Abra http://localhost:3000, entre como `analista` ou `gestor` e pergunte. Pelo terminal:
`infra/chat-e2e.sh analista "sua pergunta"`. Depois de mudar código do ai-core, do BFF ou do web:
`docker compose -f infra/docker-compose.yml up -d --wait --build`.

Para desenvolver um módulo fora do container, veja o README dele (`services/ai-core`, `apps/bff`,
`apps/web`): pare o serviço correspondente no compose e rode o módulo no host, nas mesmas portas.

## Usar a GPU

Opcional, para placa NVIDIA com o driver já instalado (`nvidia-smi` deve responder).

1. Instale o NVIDIA Container Toolkit pelo
   [guia oficial](https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/install-guide.html).
2. Registre o runtime no Docker. O segundo comando para os contêineres em execução na máquina:

   ```sh
   sudo nvidia-ctk runtime configure --runtime=docker
   sudo systemctl restart docker
   ```
3. No `.env`, ponha `OLLAMA_RUNTIME=nvidia` e suba de novo com `docker compose -f infra/docker-compose.yml up -d --wait`.

Depois de uma pergunta, `docker compose -f infra/docker-compose.yml exec ollama ollama ps` mostra `100% GPU`, e o
`infra/smoke.sh` confere isso. Se o modelo não couber na memória da placa, o Ollama divide com a CPU. Para voltar
à CPU, use `OLLAMA_RUNTIME=runc`.

## Serviços e portas

| Serviço | URL no host | Para quê |
|---|---|---|
| Web e BFF | http://localhost:3000 | Tela de chat, login e `/api` |
| ai-core | http://localhost:8090 | `POST /chat` (exige JWT do Keycloak) |
| LiteLLM | http://localhost:4000 | Gateway de LLM, API compatível com OpenAI (modelos `chat` e `embedding`) |
| Keycloak | http://localhost:8080 | OIDC; realm `gateway-llm`, admin em `/admin` (usuário `admin`) |
| Grafana | http://localhost:3001 | Traces (Tempo) e métricas (Prometheus); usuário `admin` |
| Prometheus | http://localhost:9090 | Métricas |
| OTel Collector | localhost:4317 (gRPC), localhost:4318 (HTTP) | Recebe OTLP de todos os módulos |
| PostgreSQL + pgvector | localhost:5432 | Bancos `aicore` e `litellm`, cada um com o próprio usuário |

As portas são publicadas só em `127.0.0.1`, para não expor os serviços à rede local. Ollama e
Tempo só são acessíveis dentro da rede do Compose.

As senhas estão no `.env`. Usuários de teste do Keycloak: `analista` e `gestor`, com as senhas
`KC_ANALISTA_PASSWORD` e `KC_GESTOR_PASSWORD`.

Exemplo de chamada ao LiteLLM:

```sh
set -a; . ./.env; set +a
curl -s localhost:4000/v1/chat/completions -H "Authorization: Bearer $LITELLM_MASTER_KEY" \
  -H 'Content-Type: application/json' \
  -d '{"model":"chat","messages":[{"role":"user","content":"diga oi"}]}'
```

## Configuração

- Chaves virtuais do LiteLLM (ADR-0014): o serviço `litellm-keys` cria as chaves `analista`,
  `gestor` e `ingestao` com os valores `LITELLM_KEY_*` do `.env` a cada `up`. É idempotente e
  troca a chave quando o valor no `.env` muda. Só o LiteLLM e esse serviço conhecem a master key.
  Ainda não há orçamento nem rate limit (Fase 4).
- O LiteLLM guarda chaves e registros de gasto no banco `litellm`. A `LITELLM_DB_PASSWORD` entra na
  URL de conexão: não use `@ : / ? #` nela.

- `.env` (fora do git) guarda segredos e os modelos do Ollama (`CHAT_MODEL`, `EMBEDDING_MODEL`).
  `infra/.env` é um symlink para ele, porque o Compose lê o `.env` da pasta do arquivo do compose.
- As senhas do PostgreSQL só valem na primeira subida com o volume vazio. Para trocá-las depois,
  apague o volume `gateway-llm_postgres-data`.
- O Keycloak roda em modo dev, sem banco: o realm de `infra/keycloak/` é importado a cada subida,
  com os segredos do `.env`.
- Trocar o `EMBEDDING_MODEL` pede os prefixos (`EMBEDDING_QUERY_PREFIX` e `EMBEDDING_DOCUMENT_PREFIX`),
  a dimensão (`EMBEDDING_DIMENSION`) e o score mínimo (`RAG_MIN_SCORE`) do modelo novo, e reenviar os
  documentos. Dimensão diferente de 768 também pede uma migração da coluna do pgvector (ADR-0018).
- O `embeddinggemma`, padrão de embedding, é distribuído sob os
  [termos de uso do Gemma](https://ai.google.dev/gemma/terms), não sob uma licença aberta padrão.

## Estrutura

```
apps/web/          tela de chat (React + Vite)
apps/bff/          login OIDC, sessão e proxy do streaming (Fastify)
services/ai-core/  POST /chat, validação do JWT e chamada ao LiteLLM (Spring Boot)
gateway/litellm/   config.yaml do LiteLLM e o script que cria as chaves virtuais
infra/             docker-compose.yml, smoke.sh e a configuração de cada serviço
docs/              spec, ADRs e pesquisas
```
