# gateway-llm

Antes de mudar algo, leia `docs/SPEC.md` (o quê e o roteiro por fases) e o índice
`docs/adr/README.md`. Não reabra decisão registrada em ADR: proponha um ADR novo.

## Ambiente local (Fase 0)

- Ferramentas: `mise install` (Node de `.node-version`, ADR-0002). Versão de Node só muda no
  `.node-version`.
- Subir: `cp .env.example .env` (só na primeira vez), depois
  `docker compose -f infra/docker-compose.yml up -d --wait`. Rode da raiz do repo.
- Verificar: `infra/smoke.sh`. Sai com 0 se tudo passar e nomeia o que falhou. Um trace leva
  ~30 s para aparecer no Tempo; o smoke já espera.
- Gate da infra: `up -d --wait` + `infra/smoke.sh` verdes. Mudou compose, config de serviço ou
  `gateway/litellm/config.yaml`? Rode o gate.
- Recriar um serviço depois de mudar a config dele: `docker compose -f infra/docker-compose.yml up -d --wait --force-recreate <serviço>`.

## Regras

- Segredo só no `.env` (gitignored). Variável nova vai no `.env.example` com `troque-me` e entra no
  serviço por interpolação `${VAR:?...}` no compose, só no serviço que precisa dela. Nunca use
  `env_file`.
- A master key do LiteLLM vai só nos serviços `litellm` e `litellm-keys` (ADR-0014). Módulo que
  chama o gateway recebe a chave virtual do perfil (`LITELLM_KEY_*`).
- `infra/.env` é um symlink versionado para `../.env`. Não o substitua por arquivo.
- Segredo do realm do Keycloak entra como placeholder `${VAR}` no JSON, resolvido na importação.
- Imagens com versão fixa, nunca `latest`.
- `turn_off_message_logging: true` no `gateway/litellm/config.yaml` é exigência do ADR-0015. Não
  remova. O smoke falha se o conteúdo do prompt aparecer num trace.
- Teste de "não vaza conteúdo" em trace espera o trace completo (span `litellm_request` presente e
  contagem estável). Trace lido pela metade esconde vazamento.
- Portas no host: LiteLLM 4000, Keycloak 8080, Grafana 3001, Prometheus 9090, Collector 4317/4318,
  Postgres 5432. A 3000 é do BFF.
