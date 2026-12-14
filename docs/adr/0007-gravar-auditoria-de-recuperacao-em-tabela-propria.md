---
id: ADR-0007
title: Gravar a auditoria de recuperação em tabela própria, além do trace
status: Aceito
date: 2026-12-14
summary: A tabela retrieval_audit guarda, por trace_id, quais trechos foram usados; traces têm retenção curta e não servem de registro durável.
modules: [ai-core]
---

# 0007. Gravar a auditoria de recuperação em tabela própria, além do trace

## Contexto
É preciso saber, para cada resposta, quais documentos e trechos foram usados. O trace mostra isso,
mas o Tempo tem retenção curta e não é feito para consulta durável.

## Decisão
Cada requisição grava na `retrieval_audit` os trechos recuperados, com `trace_id`, perfil, score,
`used_in_prompt` e `served_from_cache` (ver ADR-0012). O span `rag.retrieve` leva os mesmos IDs.

## Alternativas consideradas
- **Só o trace:** perde-se o registro quando a retenção expira.
- **Só logs:** mesma retenção curta, e consulta pior.

## Consequências
- Uma escrita a mais por requisição.
- A auditoria guarda IDs e perfil, nunca o texto da pergunta ou da resposta.

## Como validar
Teste do caso de uso de chat verifica a gravação da auditoria com o `trace_id` da requisição.
