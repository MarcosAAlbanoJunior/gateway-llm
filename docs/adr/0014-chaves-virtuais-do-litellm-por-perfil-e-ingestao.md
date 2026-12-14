---
id: ADR-0014
title: Usar uma chave virtual do LiteLLM por perfil e uma para ingestão
status: Aceito
date: 2026-12-14
summary: O ai-core escolhe a chave pelo perfil do solicitante; embeddings de ingestão usam a chave ingestao; a master key fica só no provisionamento.
modules: [ai-core, litellm]
---

# 0014. Usar uma chave virtual do LiteLLM por perfil e uma para ingestão

## Contexto
O LiteLLM aplica orçamento, rate limit e registro de custo por chave virtual. É preciso decidir quem
escolhe a chave por chamada e quem paga os embeddings da ingestão.

## Decisão
O ai-core recebe por variável de ambiente as chaves `analista`, `gestor` e `ingestao`. O adapter de
saída escolhe a chave pelo perfil do `Solicitante`; o domínio só vê as portas de modelo. Embeddings da
pergunta (busca e cache) usam a chave do perfil; embeddings dos chunks na ingestão usam `ingestao`.
Um script em `gateway/litellm/` cria as chaves com a master key no `compose up`; o ai-core nunca recebe
a master key. Orçamento estourado vira o evento de erro `budget_exceeded` no stream e
`llm_requests_total{outcome="budget_exceeded"}`, sem fallback para outra chave.

## Alternativas consideradas
- **Ingestão na chave do perfil de quem envia:** um PDF grande consome o orçamento de chat e distorce
  o custo por perfil.
- **Uma chave só:** perde orçamento e custo por perfil.

## Consequências
- Um cliente de modelo por chave no adapter.

## Como validar
Teste do adapter verifica a chave usada por perfil e na ingestão; dashboard de custo separa os três.
