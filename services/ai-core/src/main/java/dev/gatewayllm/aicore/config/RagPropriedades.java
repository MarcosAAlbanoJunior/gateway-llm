package dev.gatewayllm.aicore.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parâmetros do RAG, ajustáveis sem mudar código.
 *
 * @param dimensaoDoEmbedding dimensão da coluna do pgvector, de {@code EMBEDDING_DIMENSION} (ADR-0016)
 * @param tokensPorTrecho tamanho de cada trecho na ingestão (§5.1)
 * @param tokensDeSobreposicao tokens repetidos entre trechos vizinhos
 * @param topK quantos trechos a busca devolve para o contexto (§5.2)
 * @param scoreMinimo similaridade mínima de um trecho para entrar no contexto (ADR-0006)
 * @param versaoDoPrompt versão das instruções com contexto, no {@code promptVersion} do evento final
 * @param instrucoes prompt de sistema com contexto
 */
@ConfigurationProperties("gateway.rag")
record RagPropriedades(
        int dimensaoDoEmbedding,
        int tokensPorTrecho,
        int tokensDeSobreposicao,
        int topK,
        double scoreMinimo,
        String versaoDoPrompt,
        String instrucoes) {}
