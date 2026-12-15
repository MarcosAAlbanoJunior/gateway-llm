-- Trechos dos documentos no formato que o PgVectorStore do Spring AI lê e grava (ADR-0004, ADR-0016).
-- A dimensão vem de EMBEDDING_DIMENSION, pelo placeholder do Flyway. No compose a extensão já vem do
-- init do Postgres; o IF NOT EXISTS a cria no banco vazio do Testcontainers.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE vector_store (
    id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    content   text  NOT NULL,
    -- document_id, title, chunk_index, access_group, uploaded_by (o sub), uploaded_at.
    metadata  jsonb NOT NULL,
    embedding vector(${embedding_dimension}) NOT NULL
);

CREATE INDEX vector_store_embedding_idx ON vector_store USING hnsw (embedding vector_cosine_ops);
