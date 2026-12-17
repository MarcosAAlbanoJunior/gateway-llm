package dev.gatewayllm.aicore.adapter.out.litellm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.gatewayllm.aicore.application.ModeloFalhouException;
import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tempo e tentativas das chamadas ao modelo (ADR-0027), contra um LiteLLM falso que falha ou demora. */
class LimitesDoModeloTest {

    private static final Duration CURTO = Duration.ofMillis(400);
    private static final String SEM_TEXTO = "{\"role\":\"assistant\",\"content\":\"\"}";

    interface Resposta {
        void escrever(HttpExchange troca) throws Exception;
    }

    private HttpServer servidor;
    private final AtomicInteger pedidos = new AtomicInteger();
    private final CountDownLatch fim = new CountDownLatch(1);
    private Resposta resposta;

    @BeforeEach
    void subir() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        servidor.createContext("/", troca -> {
            pedidos.incrementAndGet();
            troca.getRequestBody().readAllBytes();
            try (troca) {
                resposta.escrever(troca);
            } catch (Exception e) {
                // O cliente desistiu.
            }
        });
        servidor.start();
    }

    @AfterEach
    void derrubar() {
        fim.countDown();
        servidor.stop(0);
    }

    private Duration limite = CURTO;

    private LiteLlmPropriedades props(int tentativas) {
        return new LiteLlmPropriedades("http://127.0.0.1:" + servidor.getAddress().getPort(), "chat", "embedding",
                "sk-analista", "sk-gestor", "sk-ingestao", "", "", 0,
                new LiteLlmPropriedades.Limites(limite, tentativas, limite, tentativas));
    }

    private LiteLlmEmbeddings embeddings(int tentativas) {
        return LiteLlmEmbeddings.criar(props(tentativas), 3, ObservationRegistry.NOOP);
    }

    private ArrayList<String> responder(int tentativas) {
        var trechos = new ArrayList<String>();
        LiteLlmModeloDeChat.criar(props(tentativas), ObservationRegistry.NOOP, Map::of)
                .responder(Perfil.ANALISTA, "i", "p", trechos::add);
        return trechos;
    }

    private static void erro500(HttpExchange troca) throws IOException {
        troca.sendResponseHeaders(500, -1);
    }

    private static void chunk(HttpExchange troca, String delta) throws IOException {
        troca.getResponseBody().write(("data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"chat\","
                + "\"choices\":[{\"index\":0,\"delta\":" + delta + ",\"finish_reason\":null}]}\n\n").getBytes(StandardCharsets.UTF_8));
        troca.getResponseBody().flush();
    }

    private static void abrirStream(HttpExchange troca) throws IOException {
        troca.getResponseHeaders().add("Content-Type", "text/event-stream");
        troca.sendResponseHeaders(200, 0);
    }

    @Test
    void semNovasTentativasDeveFazerUmPedidoSo() {
        resposta = LimitesDoModeloTest::erro500;

        assertThatThrownBy(() -> embeddings(0).doPerfil(Perfil.ANALISTA).embed("p")).hasMessageContaining("HTTP 500");
        assertThatThrownBy(() -> responder(0)).hasMessageContaining("HTTP 500");
        assertThat(pedidos).hasValue(2);
    }

    @Test
    void deveTentarDeNovoQuantasVezesForConfigurado() {
        limite = Duration.ofSeconds(20);
        resposta = LimitesDoModeloTest::erro500;

        assertThatThrownBy(() -> embeddings(1).doPerfil(Perfil.ANALISTA).embed("p")).hasMessageContaining("HTTP 500");
        assertThatThrownBy(() -> responder(1)).hasMessageContaining("HTTP 500");
        assertThat(pedidos).hasValue(4);
    }

    @Test
    void oEmbeddingDaPerguntaDeveDesistirNoLimite() {
        resposta = troca -> fim.await();

        assertThatThrownBy(() -> embeddings(0).doPerfil(Perfil.ANALISTA).embed("p")).hasMessageContaining("tempo esgotado");
    }

    @Test
    void soErroDoServidorOuFaltaDeConexaoSignificaForaDoAr() {
        resposta = LimitesDoModeloTest::erro500;
        assertThat(foraDoAr()).as("HTTP 500").isTrue();
        resposta = troca -> troca.sendResponseHeaders(400, -1);
        assertThat(foraDoAr()).as("HTTP 400").isFalse();
        resposta = troca -> fim.await();
        assertThat(foraDoAr()).as("demorou: pode estar carregando").isFalse();
        resposta = troca -> {
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(200, 0);
            troca.getResponseBody().write("<html>".getBytes(StandardCharsets.UTF_8));
        };
        assertThat(foraDoAr()).as("resposta inválida").isFalse();
        servidor.stop(0);
        assertThat(foraDoAr()).as("sem conexão").isTrue();
    }

    private boolean foraDoAr() {
        return catchThrowableOfType(ModeloFalhouException.class, () -> embeddings(0).doPerfil(Perfil.ANALISTA).embed("p")).foraDoAr();
    }

    @Test
    void aIngestaoNaoDeveUsarOLimiteDaPergunta() {
        resposta = troca -> {
            Thread.sleep(CURTO.multipliedBy(3));
            byte[] corpo = ("{\"object\":\"list\",\"model\":\"embedding\",\"data\":[{\"object\":\"embedding\",\"index\":0,"
                    + "\"embedding\":[1,2,3]}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}").getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(200, corpo.length);
            troca.getResponseBody().write(corpo);
        };

        assertThat(embeddings(0).daIngestao().embed("trecho")).containsExactly(1, 2, 3);
    }

    @Test
    void aRespostaDeveDesistirSeOPrimeiroTextoNaoChega() {
        resposta = troca -> {
            abrirStream(troca);
            chunk(troca, SEM_TEXTO);
            fim.await();
        };

        assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                assertThatThrownBy(() -> responder(0)).hasMessage("chat: tempo esgotado (TimeoutException)"));
    }

    @Test
    void depoisDoPrimeiroTextoARespostaPodeDemorar() {
        resposta = troca -> {
            abrirStream(troca);
            chunk(troca, "{\"content\":\"Olá\"}");
            Thread.sleep(CURTO.multipliedBy(3));
            chunk(troca, "{\"content\":\", mundo\"}");
            // O fim do stream vem sem texto, já depois do prazo.
            chunk(troca, "{}");
            Thread.sleep(100);
            troca.getResponseBody().write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
        };

        assertThat(responder(0)).containsExactly("Olá", ", mundo");
    }
}
