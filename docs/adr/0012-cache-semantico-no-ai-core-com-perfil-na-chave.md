---
id: ADR-0012
title: Fazer o cache semântico no ai-core, no pgvector, com o perfil na chave
status: Aceito
date: 2026-12-14
summary: Cache consultado depois do mascaramento e antes da busca, com chave perfil + prompt_version + modelos + similaridade; CI falha com qualquer falso acerto.
modules: [ai-core, eval]
---

# 0012. Fazer o cache semântico no ai-core, no pgvector, com o perfil na chave

## Contexto
O cache semântico entra no núcleo do projeto. Ele não pode servir a um analista uma resposta montada
com trechos de gestores, e precisa devolver as fontes da resposta original. O risco principal é o
falso acerto: perguntas próximas no embedding com respostas diferentes ("PIX noturno" e "PIX diurno").

## Decisão
Tabela de cache no pgvector, consultada pelo ai-core depois do mascaramento de PII e antes da busca.
A chave é perfil + `prompt_version` + modelo de chat + modelo de embedding, mais similaridade da
pergunta mascarada acima de um limiar alto (inicial 0,95, calibrado pelo eval). Num acerto, a
resposta volta com as fontes guardadas, `answeredWithoutModel` e `servedFromCache` marcados, e a
auditoria grava `served_from_cache`. Ingestão num grupo apaga as entradas dos perfis que o enxergam;
há também TTL. O span `cache.lookup` e uma métrica registram acerto e erro.

## Alternativas consideradas
- **Cache semântico do LiteLLM:** compara o prompt já com os trechos, então prompts parecidos com
  contextos de grupos diferentes podem casar e vazar conteúdo; não guarda fontes nem `trace_id`;
  exige Redis ou Qdrant.

## Consequências
- O perfil basta como escopo porque o mapeamento perfil para grupos é fixo (ADR-0010); se isso mudar,
  a chave precisa passar a usar o conjunto de grupos.
- Mais uma tabela e um caminho de invalidação na ingestão.

## Como validar
`eval/cache_pairs.jsonl` com paráfrases que devem acertar e pares quase iguais que não podem. O CI
falha com qualquer falso acerto no limiar configurado e reporta a taxa de acerto das paráfrases.
