package dev.gatewayllm.aicore.adapter.out.litellm;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Como chegar ao LiteLLM (ADR-0003). Só as chaves virtuais de perfil e a de ingestão, nunca a master
 * key (ADR-0014).
 *
 * @param baseUrl URL do LiteLLM, sem {@code /v1}
 * @param modelo nome do modelo de chat no {@code config.yaml} do LiteLLM
 * @param modeloDeEmbedding nome do modelo de embedding no {@code config.yaml} do LiteLLM
 * @param chaveIngestao chave dos embeddings dos trechos na ingestão
 * @param prefixoDaPergunta o que o modelo de embedding espera antes da pergunta; vazio se nada (ADR-0018)
 * @param prefixoDoTrecho o mesmo, antes de cada trecho de documento
 */
@ConfigurationProperties("gateway.litellm")
public record LiteLlmPropriedades(
        String baseUrl,
        String modelo,
        String modeloDeEmbedding,
        String chaveAnalista,
        String chaveGestor,
        String chaveIngestao,
        String prefixoDaPergunta,
        String prefixoDoTrecho) {

    /** URL da API compatível com OpenAI. */
    String urlDaApi() {
        return baseUrl.replaceAll("/+$", "") + "/v1";
    }
}
