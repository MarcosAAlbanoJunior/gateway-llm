---
id: SPEC
title: gateway-llm, plataforma de IA em miniatura
status: Aprovada
summary: Assistente com RAG sobre documentos internos, com login real (Keycloak), toda chamada a modelo pelo LiteLLM, acesso por perfil na busca, cache semântico, PII mascarado e OTel de ponta a ponta. Roteiro em fases na §9.
---

# gateway-llm

Plataforma interna de IA em miniatura: um assistente com RAG sobre documentos internos, com todas as chamadas a modelos passando por um gateway de LLM, controle de acesso por perfil e rastreabilidade de ponta a ponta de cada requisição.

O objetivo é praticar, num só repositório, o que uma plataforma corporativa de IA precisa ter: gateway, RAG, identidade, governança, segurança de dados e observabilidade.

As decisões de arquitetura estão em [`docs/adr/`](adr/README.md). Esta spec diz o quê; o ADR diz por quê.

---

## 1. Objetivos

1. Ingerir documentos (PDF, Markdown, TXT) e responder perguntas sobre eles com RAG. O chat também conversa e responde perguntas gerais, sem criar regra da empresa (ADR-0023).
2. Fazer **toda** chamada a LLM e a embeddings passar pelo gateway (LiteLLM): nenhum módulo fala direto com um provedor.
3. Autenticar o usuário de verdade (Keycloak, OIDC) e levar a identidade verificada até o núcleo de IA.
4. Rastrear cada requisição de ponta a ponta com OpenTelemetry: do clique no front até a resposta do modelo.
5. Saber, para cada resposta, **quais documentos e trechos foram usados**, com score, e conseguir abrir o trace correspondente.
6. Aplicar controle de acesso na busca: o modelo nunca recebe trecho que o usuário não pode ver.
7. Reaproveitar respostas com cache semântico que respeita o perfil.
8. Medir qualidade e custo: avaliação automatizada da busca e do cache, e métricas de tokens e custo por perfil.

### Fora do escopo (por enquanto)

- Exclusão e edição de documentos.
- Alta disponibilidade, escala horizontal e deploy em nuvem.
- Fine-tuning.

---

## 2. Stack

| Camada | Tecnologia |
|---|---|
| Núcleo de IA | Java 25 (LTS), Spring Boot 4.2, Spring AI 2.1, build por Maven Wrapper (`./mvnw`) |
| Gateway de LLM | LiteLLM Proxy |
| Banco vetorial | PostgreSQL + pgvector |
| Identidade | Keycloak (OIDC), realm importado de JSON versionado |
| BFF | Node.js 26 (LTS), TypeScript, Fastify |
| Front-end | React + TypeScript + Vite |
| Observabilidade | OpenTelemetry (SDK + Collector), Grafana Tempo (traces), Prometheus (métricas), Grafana (dashboards) |
| Modelos | Ollama local (padrão, sem custo) e um provedor externo opcional via variável de ambiente |
| Infra local | Docker Compose |
| CI | GitHub Actions |

Versões: ADR-0001 (Java e Spring) e ADR-0002 (Node 26 fixado em `.node-version` e instalado por mise). Fontes em `docs/research/2026-12-14-versoes-da-stack.md`.

---

## 3. Estrutura do repositório

```
gateway-llm/
├── apps/
│   ├── web/                 # React + Vite (chat, upload, fontes)
│   └── bff/                 # Node.js: login OIDC, sessão, serve o web, proxy de streaming
├── services/
│   └── ai-core/             # Java/Spring Boot: chat, RAG, ingestão, cache, PII, auditoria
├── gateway/
│   └── litellm/             # config.yaml do LiteLLM e script que provisiona as chaves virtuais
├── infra/
│   ├── docker-compose.yml
│   ├── keycloak/            # realm exportado (clientes, papéis, usuários de teste)
│   ├── otel-collector/      # config do collector
│   ├── prometheus/
│   └── grafana/             # datasources e dashboards provisionados
├── eval/
│   ├── dataset.jsonl        # perguntas de referência + documentos esperados
│   ├── cache_pairs.jsonl    # pares de perguntas que devem e que não podem acertar o cache
│   └── docs/                # documentos de teste usados na avaliação
├── docs/
│   ├── SPEC.md
│   ├── ARQUITETURA.md       # desenhos: o que existe e o que cada issue muda
│   ├── adr/                 # decisões de arquitetura
│   └── research/            # pesquisas com fontes
├── .github/workflows/
├── .node-version
├── package.json             # npm workspaces: apps/web e apps/bff
└── README.md
```

Cada pasta em `apps/`, `services/` e `gateway/` é um módulo independente, com o próprio build e README. `apps/web` e `apps/bff` compartilham o lockfile da raiz e uma imagem Docker: o BFF serve o build do web (ADR-0013).

---

## 4. Arquitetura

Os desenhos, com o que já existe e o que cada issue acrescenta, estão em [`ARQUITETURA.md`](ARQUITETURA.md).

### Responsabilidades

**web**
- Tela de chat com streaming da resposta.
- Painel de **fontes** nas respostas tiradas dos documentos, só com os trechos citados: documento, trecho, score e link "ver trace".
- Tela de upload de documentos; o seletor de grupo mostra só os grupos do perfil (conveniência, não controle).
- Sem token: a sessão é um cookie `httpOnly` gerido pelo BFF.

**bff**
- Login com Keycloak: cliente confidential, Authorization Code + PKCE, tokens guardados na sessão do servidor (ADR-0008).
- Serve o build estático do web e expõe `/api/*`, incluindo o callback OIDC, na mesma origem.
- Repassa o access token ao `ai-core` no header `Authorization` e o streaming (SSE) do `ai-core` para o front.
- Nunca conhece chave de LLM nem conversa com o gateway.
- Inicia o trace do lado servidor e propaga o contexto (`traceparent`).

**ai-core**
- Valida o JWT (assinatura pelo JWKS do Keycloak, `aud` contendo `ai-core`) e o converte num `Solicitante` (`sub` e perfil) (ADR-0009). O domínio não depende de Spring Security.
- Mapeia o perfil para os grupos de acesso numa função pura do domínio (ADR-0010).
- Ingestão: extração, mascaramento de PII, chunking, embeddings e gravação no pgvector com metadados.
- Chat com RAG: cache semântico, busca filtrada por permissão, score mínimo, montagem do prompt, chamada ao modelo via LiteLLM e devolução das fontes.
- Escolhe a chave virtual do LiteLLM pelo perfil, ou a de ingestão (ADR-0014).
- Auditoria: grava quais trechos foram usados em cada requisição, ligados ao `trace_id`.

**LiteLLM**
- Ponto único de saída para modelos de chat e de embeddings.
- Chaves virtuais `analista`, `gestor` e `ingestao`, com orçamento, rate limit e fallback entre modelos.
- Registro de tokens e custo por chave. Log de conteúdo de mensagens desligado.

**Keycloak**
- Realm com o cliente do BFF, audience mapper para `ai-core`, os realm roles `analista` e `gestor` e um usuário de teste para cada.

---

## 5. Fluxos

### 5.1 Ingestão de documento

1. O usuário envia o arquivo pelo `web`, escolhendo o grupo de acesso (`publico`, `analistas` ou `gestores`).
2. O `bff` repassa o arquivo ao `ai-core` com o access token.
3. O `ai-core`:
   1. Recusa com 403 se o grupo não estiver entre os grupos do perfil (ADR-0011).
   2. Extrai o texto (Tika, via Spring AI).
   3. Mascara PII no texto inteiro, com marcadores numerados por documento (`[CPF_1]`). Só o texto mascarado segue e é persistido (ADR-0015).
   4. Divide em chunks pela estrutura: uma seção por chunk, com o título dela e teto de 200 tokens (ADR-0017).
   5. Gera os embeddings **pelo LiteLLM**, com a chave `ingestao`.
   6. Grava cada chunk no pgvector com os metadados: `document_id`, `title`, `chunk_index`, `access_group`, `uploaded_by` (o `sub` do JWT), `uploaded_at`, `embedding_model`. A busca só vê os trechos do modelo e do prefixo em uso (ADR-0018).
   7. Apaga as entradas do cache semântico dos perfis que enxergam o grupo.
4. Responde com o `document_id` e a quantidade de chunks gerados.

### 5.2 Pergunta com RAG

1. O usuário pergunta no `web`, que manda junto as últimas trocas da conversa. O `bff` chama `POST /chat` no `ai-core` com o access token.
2. O `ai-core`:
   1. Valida o token e resolve o perfil e os grupos.
   2. Mascara PII na pergunta e na conversa. Se houver conversa, pede ao modelo o assunto que falta na pergunta, com a chave do perfil, e o põe na frente dela para a busca (ADR-0021). Se essa chamada falhar, a pergunta segue como veio, a não ser que o modelo esteja fora do ar: aí a pergunta para na primeira chamada que falha, qualquer que seja, e a tela mostra o erro (ADR-0027).
   3. Consulta o cache semântico com a pergunta já entendida (perfil, `prompt_version`, modelos e similaridade acima do limiar). Num acerto, devolve a resposta e as fontes guardadas, com `servedFromCache: true`, grava a auditoria e encerra.
   4. Busca os chunks mais próximos **filtrando pelos grupos do perfil** (o filtro vai na própria query do banco).
      Se a pergunta for ampla (lista, resumo, comparação), ou se os trechos não responderem, uma segunda busca traz inteiro o documento que mais casou com ela, com o mesmo filtro e dentro dos limites do ADR-0026. Se nem o documento inteiro responder à pergunta ampla, o modelo tenta ainda só com os trechos da primeira busca.
   5. Se nenhum trecho passar do score mínimo, ou se o modelo disser no passo 7 que nem com o documento inteiro há resposta, pede ao modelo o tipo da pergunta (ADR-0023). Geral ou conversa: o modelo responde com o que sabe, com a conversa recente mascarada, sem fontes. Sobre a empresa, ou se a classificação falhar: o modelo explica o assunto em termos gerais e indica o RH, sem ver os trechos. Antes de mostrar, o `ai-core` confere a explicação: se ela trouxer número, data, lei, nome próprio ou afirmação sobre a empresa, sai um texto fixo no lugar (ADR-0024).
   6. Monta o prompt: responder apenas com base no contexto, citar as fontes e dizer que não sabe quando o contexto não for suficiente. O assunto da conversa, se houver, vai numa linha própria antes da pergunta.
   7. Chama o modelo via LiteLLM com streaming, com a chave do perfil e temperatura 0 (ADR-0022). Se os trechos não respondem, o modelo escreve só um sinal, que o `ai-core` não mostra. Na pergunta na negativa ("não tem…?"), ele lê a resposta inteira antes de mostrar, para achar o "não sei" (ADR-0024). As citações são renumeradas na ordem em que aparecem, e as que apontam para uma fonte inexistente saem do texto (ADR-0025).
   8. Grava a resposta no cache e a auditoria da requisição.
3. A resposta chega ao front em streaming, seguida de um evento final com as fontes e o `trace_id`.

### 5.3 Contrato do `POST /chat`

Pedido:

```json
{
  "question": "e qual o valor dele?",
  "history": [
    { "question": "Existe auxílio-creche?", "answer": "Sim, por filho [1].", "origin": "documents" }
  ]
}
```

`history` é opcional e vai da troca mais antiga à mais recente: no máximo 3 trocas, com até 500 caracteres na pergunta e 2.000 na resposta. `origin` é o do evento final daquela resposta; sem ele, a troca vale como sobre a empresa. O que passa disso recebe 400 (`{"error": "pedido_invalido"}`); o `web` corta antes de mandar, e põe em cada pergunta anterior o assunto com que ela foi entendida. A conversa é texto do usuário: serve para achar o assunto da pergunta, nunca como instrução nem como fonte. Numa pergunta geral, ela também vai ao modelo que responde, na mensagem do usuário, menos as trocas sobre a empresa (`documents` e `not_found`).

Evento final do stream:

```json
{
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "model": "ollama/llama3.1",
  "promptVersion": "rag-v5",
  "usage": { "inputTokens": 1240, "outputTokens": 210 },
  "sources": [
    {
      "documentId": "doc-123",
      "title": "Política de limites PIX",
      "chunkIndex": 4,
      "score": 0.87,
      "excerpt": "O limite diário no período noturno..."
    }
  ],
  "answeredWithoutModel": false,
  "servedFromCache": false,
  "incomplete": false,
  "subject": null,
  "origin": "documents"
}
```

`sources` traz só os trechos que a resposta citou, na ordem dos números do texto: o primeiro é o `[1]`. Se ela não citou nenhum, vai o trecho mais parecido com ela (ADR-0025).

`incomplete` é `true` quando a pergunta pedia o documento inteiro e um limite da pesquisa, ou uma falha na segunda busca, o cortou, mesmo quando a resposta é "não encontrei"; a tela avisa que a resposta pode estar incompleta (ADR-0026).

`subject` é o assunto tirado da conversa para entender a pergunta (`"auxílio-creche"`), ou `null` se ela foi usada como veio. `usage` e `answeredWithoutModel` falam só da resposta mostrada (com o texto fixo, `answeredWithoutModel` é `true`, `model` vem vazio e `usage`, zerado); as chamadas que acham o assunto, o tipo e o alcance da pergunta, e a tentativa de responder pelos documentos, não entram neles.

`origin` diz de onde veio a resposta (ADR-0023), e a tela o mostra ao usuário:

| `origin` | Quando | Na tela |
|---|---|---|
| `documents` | Os trechos achados respondem | "Com base nos documentos", com as fontes |
| `general` | Pergunta geral, respondida com o que o modelo sabe | "Conhecimento geral, não é regra da empresa." |
| `conversation` | Cumprimento, agradecimento ou pergunta sobre o assistente | Nada |
| `not_found` | Pergunta sobre a empresa que os documentos não respondem | "Não encontrei isso nos documentos. Confirme com o RH.", igual para todos os perfis |

Evento de erro tipado, quando o orçamento da chave do perfil estoura no LiteLLM: `{"error": "budget_exceeded", "traceId": "..."}`. Não há fallback para outra chave.

Um teste de contrato no `ai-core` fixa esses JSONs; o tipo TypeScript correspondente fica em `apps/web`.

---

## 6. Observabilidade

### 6.1 Um trace por requisição

O contexto é propagado com `traceparent` em todas as chamadas: `web` → `bff` → `ai-core` → LiteLLM.

Spans esperados no `ai-core` para uma pergunta:

| Span | Atributos principais |
|---|---|
| `chat.request` | `user.profile`, `enduser.id` (o `sub`), `prompt.version` |
| `pii.mask` | `pii.entities_masked` (quantidade, nunca o valor) |
| `cache.lookup` | `cache.hit`, `cache.similarity` |
| `rag.retrieve` | `rag.top_k`, `rag.access_groups`, `rag.best_score`, `rag.document_ids`, `rag.chunk_ids` |
| `rag.threshold_check` | `rag.min_score`, `rag.passed` |
| `llm.chat` | `gen_ai.request.model`, `gen_ai.usage.input_tokens`, `gen_ai.usage.output_tokens` |
| `audit.write` | `audit.record_id` |

- Os atributos de LLM seguem as convenções semânticas de IA generativa do OpenTelemetry (`gen_ai.*`).
- **Nenhum span ou log carrega texto de pergunta, resposta ou documento sem mascaramento**, nem nome ou e-mail do usuário. IDs de documentos, chunks e o `sub` podem ir.
- O LiteLLM também exporta seus spans via OpenTelemetry, com o log de conteúdo de mensagens desligado (conferir a opção na documentação da versão usada).

### 6.2 Quais documentos foram acessados

A resposta fica disponível em três lugares, por motivos diferentes:

1. **No trace** (`rag.retrieve`): para investigar uma resposta ruim junto com latência e tokens.
2. **Na tabela de auditoria**: para consulta durável, já que traces têm retenção curta.
3. **Na tela**: para o usuário conferir as fontes.

Tabela `retrieval_audit`:

| Coluna | Tipo |
|---|---|
| `id` | uuid |
| `trace_id` | text |
| `user_profile` | text |
| `document_id` | text |
| `chunk_id` | text |
| `score` | numeric |
| `used_in_prompt` | boolean |
| `served_from_cache` | boolean |
| `created_at` | timestamptz |

### 6.3 Métricas (Prometheus)

- `llm_requests_total{profile, model, outcome}` (`outcome` inclui `budget_exceeded`)
- `llm_tokens_total{profile, model, direction}`
- `llm_cost_total{profile, model}` (a partir dos dados do LiteLLM; `profile` inclui `ingestao`)
- `llm_request_duration_seconds{model}` (histograma)
- `rag_retrieval_best_score` (histograma)
- `rag_answered_without_model_total` (perguntas sem contexto suficiente)
- `rag_cache_lookups_total{profile, outcome}` (`hit` ou `miss`)
- `pii_entities_masked_total{type}`

### 6.4 Dashboards (Grafana)

1. **Custo e consumo:** tokens e custo por perfil (e ingestão) e por modelo.
2. **Saúde:** latência p50/p95, taxa de erro e de fallback.
3. **Qualidade do RAG:** distribuição de scores, taxa de "não encontrei" e taxa de acerto do cache.
4. Link do trace a partir de cada resposta no front (Tempo).

---

## 7. Governança e segurança

| Controle | Onde | Como |
|---|---|---|
| Autenticação | Keycloak + `bff` | OIDC, tokens só no servidor, cookie `httpOnly; Secure; SameSite=Lax` |
| Identidade no núcleo | `ai-core` | JWT validado (assinatura e `aud=ai-core`), nunca header confiável |
| Perfil | `ai-core` | Exatamente um realm role (`analista` ou `gestor`); zero ou vários dão 403 |
| Ponto único de saída | LiteLLM | Só o `ai-core` tem a URL e as chaves virtuais; a master key fica só no provisionamento |
| Orçamento e rate limit | LiteLLM | Chaves `analista`, `gestor` e `ingestao`, com limite de gasto e de requisições |
| Fallback de modelo | LiteLLM | Se o modelo principal falhar, cai para o secundário |
| Controle de acesso na leitura | `ai-core` | Filtro pelos grupos do perfil na query do pgvector, nunca no prompt |
| Controle de acesso na escrita | `ai-core` | Upload só para grupos que o perfil enxerga |
| Cache | `ai-core` | Perfil na chave; ingestão invalida; CI falha com falso acerto |
| PII | `ai-core` | Regex determinística para CPF, e-mail e telefone, na ingestão e na pergunta, trocados por marcadores (`[CPF_1]`) |
| Contexto insuficiente | `ai-core` | Score mínimo: abaixo dele, o modelo só explica em termos gerais, e o código confere antes de mostrar (ADR-0024) |
| Segredos | todos | Variáveis de ambiente, nunca no front nem no repositório |

---

## 8. Avaliação

- `eval/dataset.jsonl`: perguntas com os documentos que deveriam ser recuperados e, opcionalmente, a resposta esperada. `synonym: true` marca a que usa palavras diferentes das do documento.

```json
{"question": "Qual o limite do PIX à noite?", "expected_documents": ["limites-pix.txt"], "expected_text": "R$ 1.000 por transação", "profile": "analista"}
{"question": "Qual a meta de bônus da diretoria?", "expected_documents": [], "profile": "analista"}
```

- O segundo exemplo testa o controle de acesso: o analista **não** pode recuperar o documento dos gestores.
- Teste automatizado no `ai-core` que calcula o **recall@k** da busca e falha se cair abaixo do limite definido.
- `eval/conversations.jsonl`: perguntas feitas no meio de uma conversa, para medir como o assunto delas é achado (ADR-0021). `kind` diz se a pergunta depende da conversa (`depends`), muda de assunto (`topic_change`), já é completa (`complete`), vem depois de várias continuações (`long`) ou não tem resposta nos documentos (`no_answer`). `split: tune` serve para ajustar as instruções; `check`, só para conferir.
- `eval/answers.jsonl`: perguntas com a resposta esperada, para contar as respostas que contradizem o documento (ADR-0021, ADR-0022). `subject` é o assunto da conversa; `right` e `wrong` são expressões regulares sobre a resposta em minúsculas e sem acentos. `split` funciona como nas conversas.
- `eval/kinds.jsonl`: mensagens da empresa (`company`), gerais (`general`) e de conversa (`conversation`), para medir como o chat as distingue (ADR-0023). `person: true` marca as perguntas sobre pessoas, em que o erro é mais grave. `split` funciona como nas conversas.
- `eval/unanswered.jsonl`: perguntas sobre a empresa sem resposta nos documentos (ADR-0024). `kind: near` tem um trecho parecido que não responde. `split: check2` é uma segunda parte reservada, também em `eval/answers.jsonl`.
- `eval/lists.jsonl`: perguntas que precisam de vários trechos (ADR-0026). `kind` é lista, comparação ou junção de dois assuntos; `expected_items` traz uma expressão regular por item esperado, e `wrong`, a do que não pode aparecer. `split` funciona como nas conversas.
- `eval/breadth.jsonl`: perguntas amplas (`broad: true`) e simples, para medir como o chat as distingue (ADR-0026).
- `eval/cache_pairs.jsonl`: pares de perguntas com o resultado esperado no cache.

```json
{"a": "Qual o limite do PIX à noite?", "b": "limite PIX noturno", "profile": "analista", "should_hit": true}
{"a": "Qual o limite do PIX noturno?", "b": "Qual o limite do PIX diurno?", "profile": "analista", "should_hit": false}
```

- Teste do cache que falha com **qualquer** falso acerto no limiar configurado e reporta a taxa de acerto das paráfrases.
- Ambos rodam no CI a cada mudança de prompt, de modelo de embedding, de chunking ou do limiar do cache.

---

## 9. Roteiro de implementação

Cada fase termina com algo funcionando de ponta a ponta.

**Fase 0: infraestrutura**
- [ ] `docker-compose` com PostgreSQL + pgvector, LiteLLM, Ollama, Keycloak, OTel Collector, Tempo, Prometheus e Grafana.
- [ ] LiteLLM respondendo a um `curl` com um modelo local.
- [ ] Keycloak subindo com o realm importado e os dois usuários de teste.

**Fase 1: chat simples pelo gateway, com login**
- [ ] `ai-core` com `POST /chat` chamando o modelo via LiteLLM (Spring AI apontando para a API compatível com OpenAI do gateway), validando o JWT e resolvendo o perfil.
- [ ] LiteLLM ligado ao banco `litellm` e script de `gateway/litellm/` que cria as chaves virtuais `analista`, `gestor` e `ingestao` no `compose up`, sem orçamento. O `ai-core` chama o modelo com a chave do perfil desde o início e nunca recebe a master key (ADR-0014).
- [ ] OpenTelemetry automático no `ai-core`, exportando para o collector, para que o evento final do `POST /chat` traga o `traceId` real (contrato da §5.3 com `sources` vazio).
- [ ] `bff` com login OIDC, sessão em cookie, servindo o `web` e repassando o streaming.
- [ ] `web` com a tela de chat.

**Fase 2: RAG com controle de acesso**
- [ ] Mascaramento de PII (CPF, e-mail e telefone) na ingestão e na pergunta, antes de qualquer gravação no pgvector (ADR-0015).
- [ ] Ingestão (upload, chunking, embeddings via LiteLLM, pgvector) com grupo de acesso e regra de upload.
- [ ] Busca com top-k, score mínimo e filtro pelos grupos do perfil.
- [ ] Fontes devolvidas no evento final e exibidas na tela.

**Fase 3: observabilidade**
- [ ] OpenTelemetry no `bff` e no `web`, com propagação de contexto até o `ai-core` (o `ai-core` já exporta desde a Fase 1).
- [ ] Spans e atributos da seção 6.1.
- [ ] Tabela `retrieval_audit`.
- [ ] Dashboards e link "ver trace" no front.

**Fase 4: governança e segurança**
- [ ] Orçamento, rate limit e fallback nas chaves virtuais criadas na Fase 1, e evento `budget_exceeded`.

**Fase 5: qualidade e cache**
- [ ] Dataset de avaliação e teste de recall@k.
- [ ] Cache semântico com invalidação na ingestão, `cache_pairs.jsonl` e gate de zero falso acerto.
- [ ] Workflow do GitHub Actions rodando build, testes e avaliação.

**Fase 6: extras**
- [ ] Busca híbrida (vetorial + full-text do PostgreSQL).
- [ ] Reranking.
- [ ] Servidor MCP no `ai-core` expondo a busca de documentos como tool (`@McpTool` do Spring AI).

---

## 10. Critérios de pronto

- [ ] `docker compose up` sobe tudo e o README explica como usar em poucos passos.
- [ ] Uma pergunta respondida mostra as fontes na tela e o trace completo no Grafana, com os documentos acessados.
- [ ] Requisição ao `ai-core` sem JWT válido com `aud=ai-core` é recusada.
- [ ] O analista não recebe conteúdo de documento restrito a gestores, nem na resposta, nem nas fontes, nem pelo cache.
- [ ] O analista não consegue enviar documento para o grupo `gestores`.
- [ ] Uma pergunta sobre a empresa sem resposta nos documentos recebe uma explicação geral, sem dado nem regra inventados, e a indicação do RH; pergunta geral e conversa são respondidas, com a origem na tela.
- [ ] Nenhum log, span ou registro do banco contém CPF, e-mail ou telefone em texto puro.
- [ ] O CI falha se o recall@k cair abaixo do limite ou se o cache tiver um falso acerto.
