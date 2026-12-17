package dev.gatewayllm.aicore.adapter.out.litellm;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import dev.gatewayllm.aicore.application.Uso;
import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Adapter contra um LiteLLM falso: um servidor HTTP local que responde em SSE como a API da OpenAI. */
class LiteLlmModeloDeChatTest {

    private HttpServer servidor;
    private final List<String> autorizacoes = new CopyOnWriteArrayList<>();
    private final List<String> corpos = new CopyOnWriteArrayList<>();

    @BeforeEach
    void subirLiteLlmFalso() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/v1/chat/completions", troca -> {
            autorizacoes.add(troca.getRequestHeaders().getFirst("Authorization"));
            corpos.add(new String(troca.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            troca.getResponseHeaders().add("Content-Type", "text/event-stream");
            troca.sendResponseHeaders(200, 0);
            try (var saida = troca.getResponseBody()) {
                for (String pedaco : List.of("Olá", ", ", "mundo")) {
                    saida.write(chunk("{\"role\":\"assistant\",\"content\":\"" + pedaco + "\"}", "null").getBytes(StandardCharsets.UTF_8));
                    saida.flush();
                }
                saida.write(chunk("{}", "\"stop\"").getBytes(StandardCharsets.UTF_8));
                // Com stream_options.include_usage, o último chunk traz só o uso, sem choices.
                saida.write(("data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,"
                        + "\"model\":\"ollama_chat/llama3.2:1b\",\"choices\":[],"
                        + "\"usage\":{\"prompt_tokens\":42,\"completion_tokens\":7,\"total_tokens\":49}}\n\n")
                        .getBytes(StandardCharsets.UTF_8));
                saida.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            }
        });
        servidor.start();
    }

    private static String chunk(String delta, String finishReason) {
        return "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"chat\","
                + "\"choices\":[{\"index\":0,\"delta\":" + delta + ",\"finish_reason\":" + finishReason + "}]}\n\n";
    }

    @AfterEach
    void derrubar() {
        servidor.stop(0);
    }

    private LiteLlmModeloDeChat adapter() {
        String url = "http://127.0.0.1:" + servidor.getAddress().getPort();
        return LiteLlmModeloDeChat.criar(new LiteLlmPropriedades(url, "chat", "embedding", "sk-analista", "sk-gestor", "sk-ingestao", "", "", 0.3, LimitesDeTeste.PADRAO), ObservationRegistry.NOOP, Map::of);
    }

    @Test
    void deveEntregarOsTrechosDoStreamEmOrdem() {
        var trechos = new ArrayList<String>();

        adapter().responder(Perfil.ANALISTA, "instruções", "oi?", trechos::add);

        assertThat(trechos).containsExactly("Olá", ", ", "mundo");
        assertThat(corpos.getFirst()).contains("\"model\":\"chat\"").contains("oi?").contains("instruções");
    }

    @Test
    void deveResponderComATemperaturaConfigurada() {
        adapter().responder(Perfil.ANALISTA, "i", "p", t -> {});

        assertThat(JsonMapper.shared().readTree(corpos.getFirst()).path("temperature").asDouble(-1)).isEqualTo(0.3);
    }

    @Test
    void deveUsarAChaveDoPerfilDoSolicitante() {
        var adapter = adapter();

        adapter.responder(Perfil.ANALISTA, "i", "p", t -> {});
        adapter.responder(Perfil.GESTOR, "i", "p", t -> {});

        assertThat(autorizacoes).containsExactly("Bearer sk-analista", "Bearer sk-gestor");
    }

    @Test
    void deveDevolverOModeloEOUsoInformadosNoFimDoStream() {
        var resposta = adapter().responder(Perfil.ANALISTA, "i", "p", t -> {});

        assertThat(resposta.uso()).isEqualTo(new Uso(42, 7));
        assertThat(resposta.modelo()).isEqualTo("ollama_chat/llama3.2:1b");
        assertThat(corpos.getFirst()).containsPattern("\"include_usage\"\\s*:\\s*true");
    }
}
