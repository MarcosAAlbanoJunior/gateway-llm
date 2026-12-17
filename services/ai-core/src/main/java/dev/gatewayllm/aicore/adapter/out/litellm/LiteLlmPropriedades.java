package dev.gatewayllm.aicore.adapter.out.litellm;

import java.time.Duration;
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
 * @param temperaturaDaResposta de {@code CHAT_TEMPERATURE}; não vale para achar o assunto, que usa sempre 0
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
        String prefixoDoTrecho,
        double temperaturaDaResposta,
        Limites limites) {

    /**
     * Até onde esperar o modelo (ADR-0027). Cobrem a carga dele na memória, também na CPU. A ingestão não os usa.
     *
     * @param tempoDoEmbedding de cada tentativa de embedding da pergunta
     * @param tentativasDoEmbedding quantas vezes repetir o embedding da pergunta depois de uma falha
     * @param tempoAteOPrimeiroTexto do pedido da resposta até o primeiro trecho de texto, somadas as novas tentativas
     * @param tentativasDaResposta quantas vezes repetir o pedido da resposta que falhou antes de começar
     */
    public record Limites(
            Duration tempoDoEmbedding, int tentativasDoEmbedding, Duration tempoAteOPrimeiroTexto, int tentativasDaResposta) {}

    /** URL da API compatível com OpenAI. */
    String urlDaApi() {
        return baseUrl.replaceAll("/+$", "") + "/v1";
    }
}
