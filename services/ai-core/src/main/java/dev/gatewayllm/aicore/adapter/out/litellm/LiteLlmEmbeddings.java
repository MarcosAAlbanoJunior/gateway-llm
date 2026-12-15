package dev.gatewayllm.aicore.adapter.out.litellm;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;

/**
 * Modelos de embedding pelo LiteLLM (ADR-0003), um por chave virtual (ADR-0014). Os trechos da
 * ingestão usam a chave {@code ingestao}. Todo vetor devolvido é conferido contra a dimensão da
 * coluna do pgvector ({@code EMBEDDING_DIMENSION}, ADR-0016).
 */
public final class LiteLlmEmbeddings {

    private final EmbeddingModel ingestao;

    private LiteLlmEmbeddings(EmbeddingModel ingestao) {
        this.ingestao = ingestao;
    }

    public static LiteLlmEmbeddings criar(LiteLlmPropriedades props, int dimensao) {
        return new LiteLlmEmbeddings(cliente(props, props.chaveIngestao(), dimensao));
    }

    /** Modelo dos embeddings dos trechos na ingestão, com a chave {@code ingestao}. */
    public EmbeddingModel daIngestao() {
        return ingestao;
    }

    private static EmbeddingModel cliente(LiteLlmPropriedades props, String chave, int dimensao) {
        var opcoes = OpenAiEmbeddingOptions.builder()
                .baseUrl(props.urlDaApi())
                .apiKey(chave)
                .model(props.modeloDeEmbedding())
                // Sem isto o SDK pede base64. O LiteLLM descarta o parâmetro para o Ollama (drop_params).
                .encodingFormat(OpenAiEmbeddingOptions.EncodingFormat.FLOAT)
                .build();
        return new DimensaoConferida(OpenAiEmbeddingModel.builder().options(opcoes).build(), dimensao);
    }

    /** Falha com uma mensagem que nomeia a variável quando o vetor não tem a dimensão da coluna. */
    static final class DimensaoConferida implements EmbeddingModel {

        private final EmbeddingModel modelo;
        private final int dimensao;

        DimensaoConferida(EmbeddingModel modelo, int dimensao) {
            this.modelo = modelo;
            this.dimensao = dimensao;
        }

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            EmbeddingResponse resposta = modelo.call(request);
            resposta.getResults().forEach(e -> conferir(e.getOutput()));
            return resposta;
        }

        @Override
        public float[] embed(Document document) {
            return conferir(modelo.embed(document));
        }

        @Override
        public int dimensions() {
            return dimensao;
        }

        private float[] conferir(float[] vetor) {
            if (vetor.length != dimensao) {
                throw new IllegalStateException("o modelo de embedding devolveu " + vetor.length
                        + " dimensões, mas EMBEDDING_DIMENSION é " + dimensao
                        + "; ajuste a variável ao EMBEDDING_MODEL e crie uma migração nova (ADR-0016)");
            }
            return vetor;
        }
    }
}
