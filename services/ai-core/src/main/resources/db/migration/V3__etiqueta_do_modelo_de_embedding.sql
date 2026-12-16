-- A busca só vê os trechos do modelo de embedding em uso (ADR-0018), pela chave embedding_model dos
-- metadados. Os trechos gravados antes dela vieram do nomic-embed-text, o padrão até aqui. Quem usava
-- outro modelo precisa reenviar os documentos.
UPDATE vector_store
SET metadata = metadata || '{"embedding_model": "nomic-embed-text"}'::jsonb
WHERE NOT jsonb_exists(metadata, 'embedding_model');
