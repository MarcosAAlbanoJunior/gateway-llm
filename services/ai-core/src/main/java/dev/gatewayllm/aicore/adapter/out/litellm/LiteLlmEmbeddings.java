package dev.gatewayllm.aicore.adapter.out.litellm;

import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.ObservationRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;

/**
 * Modelos de embedding pelo LiteLLM (ADR-0003), um por chave virtual (ADR-0014). Os trechos da
 * ingestão usam a chave {@code ingestao}; a pergunta (busca e, depois, cache) usa a chave do perfil. Cada lado põe antes do texto o
 * prefixo que o modelo espera (ADR-0018). Todo vetor devolvido é conferido contra a dimensão da coluna
 * do pgvector ({@code EMBEDDING_DIMENSION}, ADR-0016).
 */
public final class LiteLlmEmbeddings {

    private final EmbeddingModel ingestao;
    private final Map<Perfil, EmbeddingModel> porPerfil;

    private LiteLlmEmbeddings(EmbeddingModel ingestao, Map<Perfil, EmbeddingModel> porPerfil) {
        this.ingestao = ingestao;
        this.porPerfil = Map.copyOf(porPerfil);
    }

    public static LiteLlmEmbeddings criar(LiteLlmPropriedades props, int dimensao, ObservationRegistry observacoes) {
        Consumer<OpenAiEmbeddingOptions.Builder> daPergunta = opcoes -> opcoes
                .timeout(props.limites().tempoDoEmbedding()).maxRetries(props.limites().tentativasDoEmbedding());
        var porPerfil = new EnumMap<Perfil, EmbeddingModel>(Perfil.class);
        porPerfil.put(Perfil.ANALISTA, cliente("embedding da pergunta", props, props.chaveAnalista(), props.prefixoDaPergunta(), dimensao, observacoes, daPergunta));
        porPerfil.put(Perfil.GESTOR, cliente("embedding da pergunta", props, props.chaveGestor(), props.prefixoDaPergunta(), dimensao, observacoes, daPergunta));
        var ingestao = cliente(
                "embedding da ingestão", props, props.chaveIngestao(), props.prefixoDoTrecho(), dimensao, observacoes,
                // Ficam os padrões do Spring AI, 60 s por lote e 2 novas tentativas: aqui ninguém espera na tela.
                opcoes -> {});
        return new LiteLlmEmbeddings(ingestao, porPerfil);
    }

    /** Modelo do embedding da pergunta, com a chave do perfil. */
    public EmbeddingModel doPerfil(Perfil perfil) {
        return porPerfil.get(perfil);
    }

    /** Um modelo por perfil, para quem precisa de todos (o adapter do pgvector). */
    public Map<Perfil, EmbeddingModel> porPerfil() {
        return porPerfil;
    }

    /** Modelo dos embeddings dos trechos na ingestão, com a chave {@code ingestao}. */
    public EmbeddingModel daIngestao() {
        return ingestao;
    }

    private static EmbeddingModel cliente(
            String chamada, LiteLlmPropriedades props, String chave, String prefixo, int dimensao, ObservationRegistry observacoes,
            Consumer<OpenAiEmbeddingOptions.Builder> limites) {
        var opcoes = OpenAiEmbeddingOptions.builder()
                .baseUrl(props.urlDaApi())
                .apiKey(chave)
                .model(props.modeloDeEmbedding())
                // Sem isto o SDK pede base64. O LiteLLM descarta o parâmetro para o Ollama (drop_params).
                .encodingFormat(OpenAiEmbeddingOptions.EncodingFormat.FLOAT);
        limites.accept(opcoes);
        return new ComPrefixo(chamada, OpenAiEmbeddingModel.builder().options(opcoes.build()).observationRegistry(observacoes).build(), prefixo, dimensao);
    }

    /** Põe o prefixo antes de cada texto e falha com uma mensagem que nomeia a variável quando o vetor não tem a dimensão da coluna. */
    static final class ComPrefixo implements EmbeddingModel {

        private final String chamada;
        private final EmbeddingModel modelo;
        private final String prefixo;
        private final int dimensao;

        ComPrefixo(String chamada, EmbeddingModel modelo, String prefixo, int dimensao) {
            this.chamada = chamada;
            this.modelo = modelo;
            this.prefixo = prefixo;
            this.dimensao = dimensao;
        }

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            var pedido = new EmbeddingRequest(
                    request.getInstructions().stream().map(texto -> prefixo + texto).toList(), request.getOptions());
            EmbeddingResponse resposta = LiteLlmFalhouException.traduzindo(chamada, () -> modelo.call(pedido));
            resposta.getResults().forEach(e -> conferir(e.getOutput()));
            return resposta;
        }

        @Override
        public float[] embed(Document document) {
            return embed(document.getText());
        }

        @Override
        public int dimensions() {
            return dimensao;
        }

        private void conferir(float[] vetor) {
            if (vetor.length != dimensao) {
                throw new IllegalStateException("o modelo de embedding devolveu " + vetor.length
                        + " dimensões, mas EMBEDDING_DIMENSION é " + dimensao
                        + "; ajuste a variável ao EMBEDDING_MODEL e crie uma migração nova (ADR-0016)");
            }
        }
    }
}
