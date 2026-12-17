-- O chat lê documentos inteiros (ADR-0026) por uma busca exata, sem o índice HNSW, que é aproximado e poderia
-- deixar trechos de fora.
CREATE INDEX vector_store_document_id_idx ON vector_store ((metadata ->> 'document_id'));
