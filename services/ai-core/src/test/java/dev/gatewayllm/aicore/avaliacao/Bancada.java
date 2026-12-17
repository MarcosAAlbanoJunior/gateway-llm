package dev.gatewayllm.aicore.avaliacao;

import dev.gatewayllm.aicore.adapter.out.litellm.LimitesDeTeste;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmAlcance;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmClassificador;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmEmbeddings;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmModeloDeChat;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmPropriedades;
import dev.gatewayllm.aicore.adapter.out.texto.DivisorPorEstrutura;
import dev.gatewayllm.aicore.application.AlcanceDaPergunta;
import dev.gatewayllm.aicore.application.AssuntoDaPergunta;
import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.application.ClassificadorDePergunta;
import dev.gatewayllm.aicore.application.Conversar;
import dev.gatewayllm.aicore.application.LimitesDaPesquisa;
import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.application.ParametrosDoRag;
import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;

/** O fluxo inteiro do chat contra o LiteLLM do compose, com os documentos de {@code eval/docs} na memória. */
final class Bancada {

    /** Os padrões do {@code application.properties}. */
    static final LimitesDaPesquisa LIMITES = new LimitesDaPesquisa(2, 12, Duration.ofSeconds(60));

    final LiteLlmPropriedades props;
    final double corte = Double.parseDouble(System.getenv("RAG_MIN_SCORE"));
    final int repeticoes = Integer.parseInt(System.getenv().getOrDefault("EVAL_REPEAT", "3"));
    final String parte = System.getenv().getOrDefault("EVAL_SPLIT", "check");
    final BuscaDeTrechos busca;
    final ModeloDeChat modelo;
    final ClassificadorDePergunta classificador;
    final AlcanceDaPergunta alcance;
    final ParametrosDoRag parametros;
    /** O último texto do modelo, antes de qualquer conferência do ai-core. */
    String ultimaResposta = "";

    Bancada() throws IOException {
        this(AvaliacaoDaDivisao.TOP_K, LIMITES);
    }

    Bancada(int topK, LimitesDaPesquisa limites) throws IOException {
        props = new LiteLlmPropriedades(System.getenv().getOrDefault("LITELLM_URL", "http://localhost:4000"), "chat", "embedding",
                Objects.requireNonNull(System.getenv("LITELLM_KEY_ANALISTA"), "carregue o .env"), "nao-usada",
                System.getenv("LITELLM_KEY_INGESTAO"), Objects.requireNonNull(System.getenv("EMBEDDING_QUERY_PREFIX")),
                Objects.requireNonNull(System.getenv("EMBEDDING_DOCUMENT_PREFIX")), 0, LimitesDeTeste.PADRAO);
        var embeddings = LiteLlmEmbeddings.criar(
                props, Integer.parseInt(System.getenv().getOrDefault("EMBEDDING_DIMENSION", "768")), ObservationRegistry.NOOP);
        var trechos = new ArrayList<AvaliacaoDaDivisao.Trecho>();
        for (var d : AvaliacaoDaDivisao.documentos().entrySet()) {
            for (String pedaco : new DivisorPorEstrutura(200).dividir(d.getValue())) {
                trechos.add(new AvaliacaoDaDivisao.Trecho(d.getKey(), pedaco, embeddings.daIngestao().embed(pedaco)));
            }
        }
        busca = (perfil, pergunta, grupos, documento, limite) -> {
            float[] vetor = embeddings.doPerfil(perfil).embed(pergunta);
            return trechos.stream()
                    .filter(t -> documento.isEmpty() || documento.get().equals(t.documento()))
                    .map(t -> new Fonte(t.documento(), t.documento(), trechos.indexOf(t),
                            AvaliacaoDaDivisao.cosseno(vetor, t.vetor()), t.texto()))
                    .sorted(Comparator.comparingDouble(Fonte::score).reversed()).limit(limite).toList();
        };
        var chat = LiteLlmModeloDeChat.criar(props, ObservationRegistry.NOOP, Map::of);
        modelo = (perfil, instrucoes, pergunta, aoReceber) -> {
            var texto = new StringBuilder();
            var resposta = chat.responder(perfil, instrucoes, pergunta, t -> {
                texto.append(t);
                aoReceber.accept(t);
            });
            ultimaResposta = texto.toString();
            return resposta;
        };
        classificador = LiteLlmClassificador.criar(props, ObservationRegistry.NOOP, Map::of);
        alcance = LiteLlmAlcance.criar(props, ObservationRegistry.NOOP, Map::of);
        var ambiente = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(ambiente);
        parametros = new ParametrosDoRag(topK, corte, "avaliacao",
                ambiente.getRequiredProperty("gateway.rag.instrucoes"), ambiente.getRequiredProperty("gateway.rag.instrucoes-gerais"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-com-sinal"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-sem-base"), limites);
    }

    Conversar conversar(AssuntoDaPergunta assuntos) {
        return conversar(assuntos, alcance);
    }

    Conversar conversar(AssuntoDaPergunta assuntos, AlcanceDaPergunta comEsteAlcance) {
        return new Conversar(modelo, busca, assuntos, classificador, comEsteAlcance, parametros, InstantSource.system());
    }
}
