---
id: ADR-0016
title: Versionar o schema do banco aicore com Flyway
status: Aceito
date: 2026-12-14
summary: O Flyway no ai-core cria e evolui as tabelas do aicore; o PgVectorStore roda com initialize-schema=false e a dimensão do vetor vem de EMBEDDING_DIMENSION.
modules: [ai-core]
---

# 0016. Versionar o schema do banco aicore com Flyway

## Contexto
A Fase 2 cria a primeira tabela do banco `aicore`: os chunks com embedding e metadados, lidos e
gravados pelo `PgVectorStore` do Spring AI (ADR-0004). As fases seguintes acrescentam
`retrieval_audit` (ADR-0007) e o cache semântico (ADR-0012). A coluna `vector(N)` depende do modelo
de embedding (`EMBEDDING_MODEL`; 768 dimensões com `nomic-embed-text`). Se o modelo mudar, a coluna e
os vetores gravados deixam de servir. O usuário `aicore` não é superusuário, e a extensão `vector`
já vem do `infra/postgres/init`.

## Decisão
O ai-core versiona o schema do `aicore` com Flyway (`spring-boot-starter-flyway`), com migrações SQL
em `services/ai-core/src/main/resources/db/migration`, aplicadas na subida.
- A migração V1 cria a tabela no formato que o `PgVectorStore` espera e o índice de similaridade.
  O Spring AI roda com `spring.ai.vectorstore.pgvector.initialize-schema=false`.
- A dimensão do vetor é o placeholder `${embedding_dimension}` do Flyway. Ele é lido de
  `EMBEDDING_DIMENSION`, que fica no `.env.example` ao lado do `EMBEDDING_MODEL`, e é o mesmo valor
  passado às `dimensions` do `PgVectorStore`.
- Uma migração aplicada nunca é editada. Mudança de schema é sempre uma migração nova.

## Alternativas consideradas
- **`initialize-schema=true` do `PgVectorStore`:** zero código, mas o schema fica fora do
  repositório e sem versão. A auditoria e o cache, que não são do `PgVectorStore`, precisariam de
  outro mecanismo. Além disso, a criação não evolui uma tabela que já existe.
- **Liquibase:** faz o mesmo, mas exige changelog em XML/YAML ou SQL anotado, e o projeto não usa
  nada que só ele ofereça (rollback, diff).
- **Scripts em `infra/postgres/init`:** só rodam com o volume vazio, não evoluem um banco que já
  existe e não chegam ao Testcontainers sem duplicação.

## Consequências
- Os testes de integração com Testcontainers aplicam as mesmas migrações da produção.
- Para trocar o modelo de embedding por outro de dimensão diferente, é preciso uma migração nova e
  reprocessar os documentos. Mudar só o `EMBEDDING_DIMENSION` não basta.
- O ai-core passa a depender do Postgres para subir.

## Como validar
O teste de integração do adapter do pgvector (Testcontainers com a imagem do compose) sobe o banco
vazio, aplica as migrações e grava e busca chunks pelo `PgVectorStore`. Se o embedding devolvido
tiver dimensão diferente de `EMBEDDING_DIMENSION`, a ingestão falha com um erro que nomeia a variável.
