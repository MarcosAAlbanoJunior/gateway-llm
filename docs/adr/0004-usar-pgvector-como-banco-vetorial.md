---
id: ADR-0004
title: Usar PostgreSQL com pgvector como banco vetorial
status: Aceito
date: 2026-12-14
summary: Um só banco para vetores, auditoria e cache; o filtro por metadados na mesma query resolve o controle de acesso.
modules: [ai-core]
---

# 0004. Usar PostgreSQL com pgvector como banco vetorial

## Contexto
O ai-core precisa guardar chunks com embeddings e metadados (`access_group`, `document_id`), a
tabela `retrieval_audit` e o cache semântico, e filtrar a busca por grupo de acesso.

## Decisão
PostgreSQL com a extensão pgvector, pelo `PgVectorStore` do Spring AI.

## Alternativas consideradas
- **Banco vetorial dedicado (Qdrant, Weaviate, Milvus):** índices mais especializados, mas mais um
  serviço, e a auditoria continuaria precisando de um banco relacional.

## Consequências
- Um serviço de dados só, transações e SQL comum entre vetores e auditoria.
- Desempenho vetorial suficiente para o volume do projeto, mas não para grande escala (fora do escopo).

## Como validar
Teste de integração (Testcontainers) do adapter de busca com filtro por grupo.
