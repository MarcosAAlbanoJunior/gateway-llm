package dev.gatewayllm.aicore.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parâmetros do RAG, ajustáveis sem mudar código.
 *
 * @param dimensaoDoEmbedding dimensão da coluna do pgvector, de {@code EMBEDDING_DIMENSION} (ADR-0016)
 * @param modeloDeEmbedding nome do {@code EMBEDDING_MODEL}, parte da etiqueta gravada em cada trecho (ADR-0018)
 * @param tokensPorTrecho tamanho máximo de cada trecho na ingestão (§5.1)
 * @param topK quantos trechos a busca devolve para o contexto (§5.2)
 * @param scoreMinimo similaridade mínima de um trecho para entrar no contexto, de {@code RAG_MIN_SCORE} (ADR-0023)
 * @param versaoDoPrompt versão das instruções com contexto, no {@code promptVersion} do evento final
 * @param instrucoes prompt de sistema com contexto
 * @param instrucoesComSinal prompt de sistema com contexto, que pede um sinal quando ele não responde (ADR-0024)
 * @param instrucoesSemBase prompt de sistema da pergunta que os documentos não respondem (ADR-0024)
 * @param buscasPorPergunta quantas buscas uma pergunta faz no máximo, de {@code RAG_MAX_SEARCHES} (ADR-0026)
 * @param trechosPorPergunta quantos trechos cabem no contexto, de {@code RAG_MAX_CHUNKS} (ADR-0026)
 * @param tempoDePesquisa depois dele não começa busca nova, de {@code RAG_SEARCH_TIME_LIMIT} (ADR-0026)
 * @param instrucoesGerais prompt de sistema da conversa e das perguntas gerais (ADR-0023)
 */
@ConfigurationProperties("gateway.rag")
record RagPropriedades(
        int dimensaoDoEmbedding,
        String modeloDeEmbedding,
        int tokensPorTrecho,
        int topK,
        double scoreMinimo,
        String versaoDoPrompt,
        String instrucoes,
        String instrucoesGerais,
        String instrucoesComSinal,
        String instrucoesSemBase,
        int buscasPorPergunta,
        int trechosPorPergunta,
        Duration tempoDePesquisa) {}
