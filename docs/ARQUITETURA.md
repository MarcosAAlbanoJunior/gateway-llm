# Arquitetura

O que existe hoje e onde cada issue aberta entra. A [spec](SPEC.md) diz o quê, e os [ADRs](adr/README.md), por quê.

**Como ler:** verde, com linha cheia, já está na `main`. Laranja, com linha tracejada, é plano, com o número da
issue ou da fase do roteiro (SPEC §9).

## 1. Visão geral

```mermaid
flowchart TB
  nav["<b>Navegador</b><br/>web: React (chat, upload, fontes)"]

  subgraph apps["Aplicações"]
    bff["<b>bff</b> :3000<br/>Node, Fastify<br/>login OIDC, proxy do SSE<br/>sessões em memória"]
    core["<b>ai-core</b> :8090<br/>Java 25, Spring Boot<br/>RAG, ingestão, PII, acesso por perfil"]
  end

  kc["<b>Keycloak</b> :8080<br/>papéis analista e gestor"]

  subgraph ia["Gateway e modelos"]
    llm["<b>LiteLLM</b> :4000<br/>uma chave por perfil<br/>e uma para a ingestão"]
    oll["<b>Ollama</b><br/>CPU, ou GPU NVIDIA opcional<br/>modelo de chat e embeddinggemma"]
    lim["Orçamento, rate limit<br/>e fallback<br/><b>Fase 4</b>"]
  end

  subgraph dados["PostgreSQL 18 + pgvector :5432"]
    vs[("<b>aicore</b><br/>vector_store<br/>trechos mascarados")]
    aud[("<b>aicore</b><br/>retrieval_audit<br/><b>#34</b>")]
    cache[("<b>aicore</b><br/>cache semântico<br/><b>Fase 5</b>")]
    ldb[("<b>litellm</b><br/>chaves e gasto")]
  end

  obs["<b>Observabilidade</b><br/>ver o desenho 3"]

  nav -->|"HTTP e SSE, cookie de sessão"| bff
  nav -->|"formulário de login"| kc
  bff -->|"código + PKCE"| kc
  bff -->|"HTTP e SSE, com o JWT"| core
  core -->|"JWKS"| kc
  core -->|"chat e embeddings"| llm
  llm --> oll
  core -->|"busca filtrada por grupo"| vs
  llm --> ldb
  bff -->|"OTLP"| obs
  core -->|"OTLP"| obs
  llm -->|"OTLP"| obs

  core -.-> aud
  core -.-> cache
  llm -.- lim

  classDef hoje fill:#d9f2e3,stroke:#1f7a4d,color:#10301f
  classDef plano fill:#ffe9cc,stroke:#c26a00,color:#4a2900,stroke-dasharray:5 4
  class nav,bff,core,kc,llm,oll,vs,ldb,obs hoje
  class lim,aud,cache plano
```

- Só o ai-core chama o LiteLLM, e só o LiteLLM chama os modelos (ADR-0003).
- Não há cache hoje, de nenhum tipo. O semântico vai ficar no próprio ai-core (ADR-0012).
- O Ollama roda na CPU; `OLLAMA_RUNTIME=nvidia` no `.env` o põe na placa (README, "Usar a GPU").
- As sessões do BFF estão na memória: reiniciá-lo desloga todo mundo.

## 2. O caminho de uma pergunta

```mermaid
flowchart TB
  p(["Pergunta + até 3 trocas anteriores"])
  jwt["Valida o JWT<br/>perfil e grupos"]
  pii["Mascara CPF, e-mail e telefone"]
  ass{"Já há<br/>conversa?"}
  falta["Acha o assunto que falta<br/>(modelo de chat)"]
  hit["Cache semântico<br/><b>Fase 5</b>"]
  busca["Busca os 4 trechos mais próximos<br/>só dos grupos do perfil<br/>(embedding + pgvector)"]
  corte{"Algum passa do<br/>score mínimo?"}
  tipo{"Sobre a empresa,<br/>geral ou conversa?<br/>(modelo de chat)"}
  ajuda["Explica em termos gerais<br/>e indica o RH<br/>(modelo de chat)"]
  confere{"Traz dado, nome ou<br/>regra da empresa?"}
  nao["Texto fixo:<br/>não encontrei, veja com o RH"]
  serve{"Os trechos<br/>respondem?"}
  modelo["Responde com o contexto<br/>(modelo de chat, em streaming)"]
  geral["Conversa ou responde com<br/>conhecimento geral, sem fontes<br/>(modelo de chat, em streaming)"]
  citadas["Só as fontes citadas<br/><b>#56</b>"]
  mais["Pesquisa de novo<br/>se faltar informação<br/><b>#50</b>"]
  aud["Grava a auditoria<br/><b>#34</b>"]
  fim(["Evento final: origem, fontes, assunto e traceId"])

  p --> jwt --> pii --> ass
  ass -->|"sim"| falta --> busca
  ass -->|"não"| busca
  busca --> corte
  corte -->|"não"| tipo
  tipo -->|"empresa, ou na dúvida"| ajuda --> confere
  confere -->|"sim"| nao --> fim
  confere -->|"não"| fim
  tipo -->|"geral ou conversa"| geral --> fim
  corte -->|"sim"| modelo --> serve
  serve -->|"sim"| fim
  serve -->|"não"| tipo
  modelo -.-> citadas -.-> fim
  modelo -.-> mais -.-> busca
  falta -.-> hit
  ass -.->|"não"| hit
  hit -.->|"não achou"| busca
  hit -.->|"achou"| aud
  nao -.-> aud
  modelo -.-> aud

  classDef hoje fill:#d9f2e3,stroke:#1f7a4d,color:#10301f
  classDef plano fill:#ffe9cc,stroke:#c26a00,color:#4a2900,stroke-dasharray:5 4
  class p,jwt,pii,ass,falta,busca,corte,tipo,ajuda,confere,nao,serve,geral,modelo,fim hoje
  class hit,aud,citadas,mais plano
```

A busca roda antes da classificação: uma pergunta que parece geral ("quem é Fulana?") pode estar respondida num
documento (ADR-0023). Quem diz se os trechos respondem é o próprio modelo, na mesma chamada (ADR-0024). Quantas buscas a #50 vai permitir será decidido em ADR.

Na ingestão, o ai-core confere o grupo, extrai o texto (Tika), mascara, divide por seção, gera os embeddings com
a chave `ingestao` e grava no `vector_store` (SPEC §5.1).

## 3. Observabilidade

```mermaid
flowchart LR
  web["web<br/>trace desde o navegador<br/><b>#37</b>"]
  bff["<b>bff</b>"]
  core["<b>ai-core</b>"]
  llm["<b>LiteLLM</b>"]
  passos["Passos do RAG no trace<br/><b>#33</b>"]
  met["Métricas do RAG e do modelo<br/><b>#35</b>"]
  col["<b>OTel Collector</b><br/>:4317 e :4318"]
  tempo[("<b>Tempo</b><br/>traces")]
  prom[("<b>Prometheus</b> :9090<br/>por ora, só métricas do<br/>collector e dele mesmo")]
  graf["<b>Grafana</b> :3001<br/>consulta livre"]
  dash["3 dashboards<br/><b>#36</b>"]
  lang["Langfuse, em avaliação<br/><b>#39</b>"]
  log["<b>Logs</b><br/>só a saída dos contêineres<br/>sem coleta nem busca"]
  coleta["Logs num lugar só,<br/>pesquisáveis e com traceId<br/><b>#46</b>"]

  bff -->|"traces"| col
  core -->|"traces"| col
  llm -->|"traces"| col
  col --> tempo --> graf
  col -->|"métricas"| prom --> graf
  bff --> log
  core -->|"erro do modelo<br/>sem o texto do pedido"| log
  llm --> log

  web -.-> col
  core -.-> passos -.-> col
  core -.-> met -.-> col
  graf -.- dash
  log -.-> coleta -.-> graf
  col -.-> lang

  classDef hoje fill:#d9f2e3,stroke:#1f7a4d,color:#10301f
  classDef plano fill:#ffe9cc,stroke:#c26a00,color:#4a2900,stroke-dasharray:5 4
  class bff,core,llm,col,tempo,prom,graf,log hoje
  class web,passos,met,dash,lang,coleta plano
```

- Uma pergunta gera um trace só, do BFF ao LiteLLM, sem texto de pergunta, resposta ou documento (ADR-0019).
- Onde os logs vão ficar e como chegam lá será decidido num ADR, na #46.

## O que cada issue muda no desenho

| Issue | O que entra | Onde | Depende de |
|---|---|---|---|
| [#33](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/33) | Um span para cada passo do RAG | ai-core | |
| [#34](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/34) | Tabela `retrieval_audit` | ai-core, banco `aicore` | |
| [#35](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/35) | Métricas do ai-core, pelo collector | ai-core, collector, Prometheus | |
| [#36](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/36) | Dashboards de consumo, saúde e qualidade | Grafana | #35 |
| [#37](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/37) | Trace desde o navegador e link "ver trace" | web, BFF, collector | |
| [#38](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/38) | Nada: o smoke passa a conferir a Fase 3 inteira | `infra/smoke.sh` | #33 a #37 |
| [#46](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/46) | Logs num lugar só, pesquisáveis e ligados ao trace | infra, BFF, ai-core, Grafana | |
| [#56](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/56) | Só as fontes que a resposta citou | ai-core, web | |
| [#50](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/50) | Mais de uma busca por pergunta, quando preciso | ai-core | |
| [#39](https://github.com/MarcosAAlbanoJunior/gateway-llm/issues/39) | Talvez o Langfuse, depois de um ADR | collector | #33 |

Ainda sem issue: orçamento, rate limit e fallback (Fase 4), cache semântico (Fase 5), busca híbrida, reranking e
servidor MCP (Fase 6, fora do desenho).
