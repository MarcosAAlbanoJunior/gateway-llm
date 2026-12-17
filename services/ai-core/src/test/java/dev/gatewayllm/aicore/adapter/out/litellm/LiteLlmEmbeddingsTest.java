package dev.gatewayllm.aicore.adapter.out.litellm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

/** Embeddings contra um LiteLLM falso, que responde como {@code /v1/embeddings} da OpenAI. */
class LiteLlmEmbeddingsTest {

    private HttpServer servidor;
    private final List<String> autorizacoes = new CopyOnWriteArrayList<>();
    private final List<String> corpos = new CopyOnWriteArrayList<>();
    private volatile int dimensaoDevolvida = 3;

    @BeforeEach
    void subirLiteLlmFalso() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/v1/embeddings", troca -> {
            autorizacoes.add(troca.getRequestHeaders().getFirst("Authorization"));
            corpos.add(new String(troca.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String vetor = Collections.nCopies(dimensaoDevolvida, "0.5").stream().collect(Collectors.joining(",", "[", "]"));
            byte[] corpo = ("{\"object\":\"list\",\"model\":\"embedding\","
                    + "\"data\":[{\"object\":\"embedding\",\"index\":0,\"embedding\":" + vetor + "}],"
                    + "\"usage\":{\"prompt_tokens\":2,\"total_tokens\":2}}").getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(200, corpo.length);
            try (var saida = troca.getResponseBody()) {
                saida.write(corpo);
            }
        });
        servidor.start();
    }

    @AfterEach
    void derrubar() {
        servidor.stop(0);
    }

    private LiteLlmEmbeddings adapter(int dimensao) {
        String url = "http://127.0.0.1:" + servidor.getAddress().getPort();
        var props = new LiteLlmPropriedades(url, "chat", "embedding", "sk-analista", "sk-gestor", "sk-ingestao",
                "pergunta: ", "trecho: ", 0, LimitesDeTeste.PADRAO);
        return LiteLlmEmbeddings.criar(props, dimensao, ObservationRegistry.NOOP);
    }

    @Test
    void deveGerarOsEmbeddingsDaIngestaoComAChaveIngestaoEOModeloDeEmbedding() {
        float[] vetor = adapter(3).daIngestao().embed("um trecho");

        assertThat(vetor).containsExactly(0.5f, 0.5f, 0.5f);
        assertThat(autorizacoes).containsExactly("Bearer sk-ingestao");
        assertThat(corpos.getFirst()).contains("\"model\":\"embedding\"").contains("um trecho");
    }

    @Test
    void deveGerarOEmbeddingDaPerguntaComAChaveDoPerfilENuncaAdeIngestao() {
        var adapter = adapter(3);

        adapter.doPerfil(Perfil.ANALISTA).embed("pergunta do analista");
        adapter.doPerfil(Perfil.GESTOR).embed("pergunta do gestor");

        assertThat(autorizacoes).containsExactly("Bearer sk-analista", "Bearer sk-gestor");
    }

    /** Há modelos que esperam saber se o texto é pergunta ou documento. */
    @Test
    void devePorOPrefixoDeCadaLadoAntesDoTexto() {
        var adapter = adapter(3);

        adapter.daIngestao().embed("um trecho");
        adapter.daIngestao().embed(new Document("um documento"));
        adapter.doPerfil(Perfil.ANALISTA).embed("qual o limite?");

        assertThat(corpos.get(0)).contains("\"trecho: um trecho\"");
        assertThat(corpos.get(1)).contains("\"trecho: um documento\"");
        assertThat(corpos.get(2)).contains("\"pergunta: qual o limite?\"");
    }

    @Test
    void deveFalharNomeandoAVariavelQuandoADimensaoDevolvidaDifereDaConfigurada() {
        dimensaoDevolvida = 5;

        assertThatThrownBy(() -> adapter(3).daIngestao().embed("um trecho"))
                .hasMessageContaining("EMBEDDING_DIMENSION")
                .hasMessageContaining("5")
                .hasMessageContaining("3");
    }
}
