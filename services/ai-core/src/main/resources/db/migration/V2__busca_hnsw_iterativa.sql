-- A busca filtra por access_group sobre os candidatos do índice HNSW (hnsw.ef_search, 40 por padrão).
-- Sem varredura iterativa, quando os trechos mais parecidos são de grupos que o perfil não vê, o
-- filtro esvazia o resultado e o usuário recebe "não encontrei" mesmo com trecho permitido
-- (ADR-0005). strict_order continua varrendo o índice até achar o top-k, na ordem exata. É o padrão
-- do pgvector 1.0, mas não do 0.8 (off); fixar aqui não deixa a busca depender da versão da imagem.
-- Vale para as conexões novas. O dono do banco só pode definir o parâmetro depois que a biblioteca do
-- pgvector o registra na sessão; o cast para vector a carrega.
DO $$
BEGIN
    PERFORM '[1]'::vector;
    EXECUTE format('ALTER DATABASE %I SET hnsw.iterative_scan = %L', current_database(), 'strict_order');
END
$$;
