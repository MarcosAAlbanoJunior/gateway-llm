# gateway-llm

Antes de mudar algo, leia `docs/SPEC.md` (o quê e o roteiro por fases) e o índice
`docs/adr/README.md`. O desenho do que existe e do que cada issue muda está em `docs/ARQUITETURA.md`. Não reabra decisão registrada em ADR: proponha um ADR novo.

## Ambiente local

- Ferramentas: `mise install` (Node de `.node-version`, ADR-0002). Versão de Node só muda no
  `.node-version`.
- Subir: `cp .env.example .env` (só na primeira vez), depois
  `docker compose -f infra/docker-compose.yml up -d --wait`. Rode da raiz do repo.
- Verificar: `infra/smoke.sh`. Sai com 0 se tudo passar e nomeia o que falhou. Um trace leva
  ~30 s para aparecer no Tempo; o smoke já espera.
- Gate da infra: `up -d --wait` + `infra/smoke.sh` verdes. Mudou compose, config de serviço ou
  `gateway/litellm/config.yaml`? Rode o gate.
- Recriar um serviço depois de mudar a config dele: `docker compose -f infra/docker-compose.yml up -d --wait --force-recreate <serviço>`.

## Módulos

- Node: o Node 26 vem do mise (`.node-version`). Sem mise, ponha o Node 26 no `PATH` antes de `npm`.
- Gate do ai-core (`services/ai-core`): `./mvnw verify` de dentro da pasta, com o Docker de pé. Inclui
  as regras ArchUnit (domínio e aplicação sem Spring, Jakarta, Spring AI ou Reactor; só `config` monta
  as peças) e os testes `*IT`, que sobem o Postgres com pgvector por Testcontainers (nada de H2).
- TIA do ai-core: `./mvnw -q test` roda só os testes unitários, sem Docker, em segundos; uma classe:
  `./mvnw -q test -Dtest='<Classe>Test'`. Mudou um adapter de banco ou uma migração? Rode o IT dele:
  `./mvnw -q verify -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='<Classe>IT'`.
- Avaliação da divisão em trechos (ADR-0017): com o compose de pé, em `services/ai-core`,
  `(set -a; . ../../.env; set +a; ./mvnw -q test -Dtest=AvaliacaoDaDivisao)` compara os divisores com
  `eval/dataset.jsonl` e imprime recall, scores e a calibração do score mínimo. Rode ao mudar a divisão, a
  extração ou o `EMBEDDING_MODEL` (ADR-0018). Para medir outro modelo, **pare o ai-core antes**
  (`docker compose -f infra/docker-compose.yml stop ai-core`): um upload durante a medição gravaria vetores
  de um modelo com a etiqueta do outro. Depois suba o LiteLLM com `EMBEDDING_MODEL=<modelo> docker compose
  -f infra/docker-compose.yml up -d --wait litellm` e, com o `.env` carregado, exporte
  `EMBEDDING_DIMENSION`, `EMBEDDING_QUERY_PREFIX` e `EMBEDDING_DOCUMENT_PREFIX` dele. No fim,
  `docker compose -f infra/docker-compose.yml up -d --wait` volta tudo ao `.env`. Ela não roda no `./mvnw test` nem no `verify`.
- Avaliação das perguntas de continuação (ADR-0021): com o compose de pé, em `services/ai-core`,
  `(set -a; . ../../.env; set +a; EVAL_SPLIT=tune ./mvnw -q test -Dtest=AvaliacaoDaContinuacao)` compara as
  formas de achar o assunto com `eval/conversations.jsonl`. Rode ao mudar o `CHAT_MODEL` ou as instruções de
  `LiteLlmAssuntoDaPergunta`. Ajuste olhando só a parte `tune` e confira no fim com `check`, o padrão. Leva
  alguns minutos na CPU.
- Avaliação das respostas (ADR-0021, ADR-0022): com o compose de pé, em `services/ai-core`,
  `(set -a; . ../../.env; set +a; EVAL_SPLIT=tune EVAL_TEMPERATURES=0 ./mvnw -q test -Dtest=AvaliacaoDaResposta)`
  repete cada pergunta de `eval/answers.jsonl` e conta as respostas que contradizem o documento. Rode ao mudar o
  `CHAT_MODEL`, a `CHAT_TEMPERATURE`, as instruções do RAG ou como o contexto é montado. `EVAL_REPEAT` diz quantas
  vezes (padrão 10) e `EVAL_TEMPERATURES`, quais (padrão `padrão,0.4,0.2,0`). Leia as respostas na saída de erro: a
  classe vem de expressões regulares. Com o conjunto todo e as quatro temperaturas, são milhares de chamadas.
- Avaliação do tipo da pergunta (ADR-0023): com o compose de pé, em `services/ai-core`,
  `(set -a; . ../../.env; set +a; EVAL_SPLIT=tune ./mvnw -q test -Dtest=AvaliacaoDoTipo)` passa as mensagens de
  `eval/kinds.jsonl` pelo fluxo inteiro e conta a origem da resposta. Rode ao mudar o `CHAT_MODEL`, as instruções
  ou os exemplos de `LiteLlmClassificador`, ou as `instrucoes-gerais`. O erro grave é pergunta `company` com
  origem `GERAL` ou `CONVERSA`. Leia também as respostas, na saída de erro.
- Avaliação da pergunta sem resposta nos documentos (ADR-0024): com o compose de pé, em `services/ai-core`,
  `(set -a; . ../../.env; set +a; EVAL_SPLIT=tune ./mvnw -q test -Dtest='AvaliacaoSemResposta#fluxo')` passa
  `eval/unanswered.jsonl` e as perguntas com resposta de `eval/answers.jsonl` pelo fluxo inteiro. `#comparar` compara
  as formas de saber que os trechos não respondem. Rode ao mudar o `CHAT_MODEL`, as instruções de `prompt-rag.yml` ou
  `ExplicacaoSemBase`. Leia as explicações na saída de erro: a conferência não pega toda afirmação inventada.
- Avaliação das citações (ADR-0025): com o compose de pé, em `services/ai-core`,
  `(set -a; . ../../.env; set +a; EVAL_SPLIT=dataset ./mvnw -q test -Dtest=AvaliacaoDasCitacoes)` conta as respostas
  sem citação, com citação inexistente e com o trecho certo na tela. `EVAL_SPLIT=dataset` usa o `eval/dataset.jsonl`;
  as outras partes, o `eval/answers.jsonl`. Rode ao mudar o `CHAT_MODEL`, as instruções do RAG ou a montagem do contexto.
- Avaliação da pesquisa (ADR-0026): com o compose de pé, em `services/ai-core`,
  `(set -a; . ../../.env; set +a; EVAL_SPLIT=tune ./mvnw -q test -Dtest='AvaliacaoDaPesquisa#itens')` conta os itens de
  `eval/lists.jsonl` que saem na resposta e os que têm a fonte na tela. `#alcance` confere, com `eval/breadth.jsonl`,
  se o modelo reconhece a pergunta ampla. Rode ao mudar o `CHAT_MODEL`, a busca, a divisão em trechos ou as instruções
  de `LiteLlmAlcance`. Leia as respostas na saída de erro.
- As avaliações que passam pelo fluxo inteiro montam o chat com a `Bancada`, de `src/test`, com os limites padrão.
- Texto com acento que o código usa não vai em `.properties`, que o Spring Boot lê em ISO-8859-1. As instruções do
  RAG e a versão do prompt ficam em `services/ai-core/src/main/resources/prompt-rag.yml`.
- Schema do banco `aicore`: migrações do Flyway em `services/ai-core/src/main/resources/db/migration`
  (ADR-0016). Migração aplicada não se edita; mudança é migração nova.
- Gate do web e do BFF: `npm ci && npm test && npm run build` na raiz. O `build` do BFF é só o
  typecheck: o Node 26 roda o TypeScript direto. TIA: `npm test -w apps/bff` ou `npm test -w apps/web`.
- O compose sobe ai-core e BFF (com o web) a partir do código: depois de mudar um módulo,
  `docker compose -f infra/docker-compose.yml up -d --wait --build`. O smoke faz login e chat de ponta
  a ponta.
- Rodar um módulo no host: pare o serviço no compose (`docker compose -f infra/docker-compose.yml stop
  bff`), exporte o `.env` (`set -a; . ./.env; set +a`) e rode `(cd services/ai-core && ./mvnw
  spring-boot:run)` ou `npm run build -w apps/web && npm start`. As portas são as mesmas.
- O `iss` dos tokens é sempre `http://localhost:8080/...` (`KC_HOSTNAME`); dentro do compose o
  Keycloak é `keycloak:8080` para discovery, token e JWKS. Não troque um pelo outro.
- Ponta a ponta: `infra/chat-e2e.sh [analista|gestor] ["pergunta"]` faz o login pelo formulário do
  Keycloak e imprime o SSE de `POST /api/chat`. Continuação: acrescente `--depois "pergunta anterior"
  "resposta anterior"`. Upload: `infra/chat-e2e.sh gestor --upload <arquivo>
  <grupo> ["título"]` envia por `POST /api/documents` (texto, PDF ou DOCX, até `UPLOAD_MAX_BYTES`) e
  sai com 1 se o BFF recusar. Fluxo do RAG: o gestor envia para `gestores` e pergunta; o analista faz a
  mesma pergunta e não recebe o documento. O smoke refaz esse fluxo com um marcador por execução, confere
  o 403, o 413 e que o CPF do documento chega ao banco só como `[CPF_1]`; no fim, apaga do banco o
  documento que enviou (não há exclusão pela API, ADR-0011).
- Eventos do `POST /chat`: `delta` com `{"text": ...}` por trecho e `final` (§5.3) no fim. O JSON do
  `final` é contrato: `services/ai-core/src/test/resources/contrato/evento-final-*.json` (com fontes,
  sem modelo e de continuação), conferidos pelo `ChatHttpTest` e pelo `apps/web/src/contrato.test.ts`. Mudou o formato? Mude o arquivo e os
  dois lados juntos.
- O BFF e o ai-core exportam traces por OTLP (`OTEL_EXPORTER_OTLP_ENDPOINT`, padrão `localhost:4318`), e o
  `traceId` do evento final abre a pergunta inteira no Tempo, do BFF ao LiteLLM. Antes de ligar a observação
  de outra biblioteca, confira se ela registra conteúdo (ADR-0019). Os spans próprios do RAG são do #33.

- Chamada nova ao LiteLLM passa por `LiteLlmFalhouException`: a exceção do provedor pode repetir o pedido e não pode
  chegar ao log (SPEC §6.1). O `TraceUnicoTest` confere, com um LiteLLM falso que devolve o pedido no erro.

## Regras

- `docs/ARQUITETURA.md` acompanha o código, no mesmo PR. Atualize os desenhos e a tabela de issues quando a
  mudança criar, remover ou religar serviço, banco, tabela, cache, fila, gateway, telemetria, logs ou um passo
  do caminho da pergunta:
  - O que foi entregue passa de plano (laranja, tracejado) para hoje (verde, linha cheia), e a issue sai da tabela.
  - Issue nova que muda a arquitetura entra como plano, com o número dela, quando for criada.
  - Desenhe só o que conferiu no código ou no compose. O que não existe aparece como plano ou como ausente.
  - No fim, mostre ao usuário o que mudou no desenho, com o link do arquivo. Se nada mudou, diga isso no PR.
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
  Postgres 5432, BFF 3000, ai-core 8090 (a 8081 colide com outros projetos na máquina).
