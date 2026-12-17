package dev.gatewayllm.aicore.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmEmbeddings;
import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.domain.Fonte;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Uma pergunta, um trace (§6.1): o ai-core continua o trace de quem o chamou e o leva ao LiteLLM no
 * embedding e no chat, que roda em outra thread. O LiteLLM é falso; os clientes são os da produção.
 */
@ServidorDeTeste
@AutoConfigureTracing
@ExtendWith(OutputCaptureExtension.class)
// export.enabled=false, o padrão de ServidorDeTeste, desliga também a propagação. Aqui só o envio sai.
@TestPropertySource(properties = {"management.tracing.export.enabled=true", "management.tracing.export.otlp.enabled=false"})
class TraceUnicoTest {

    static final TokensDeTeste TOKENS = new TokensDeTeste();
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String PERGUNTA = "segredo-da-pergunta";
    static final String TRECHO = "segredo-do-documento";
    static final String RESPOSTA = "segredo-da-resposta";
    static final String CONVERSA = "segredo-da-conversa";
    static final String ASSUNTO = "segredo-do-assunto";

    static final InMemorySpanExporter SPANS = InMemorySpanExporter.create();
    /** {@code traceparent} recebido em cada rota do LiteLLM. */
    static final Map<String, String> TRACEPARENTS = new ConcurrentHashMap<>();
    /** {@code traceparent} de cada procura do assunto. */
    static final List<String> PROCURAS_DO_ASSUNTO = new CopyOnWriteArrayList<>();
    /** Os eventos de log do adapter do LiteLLM. */
    static final ListAppender<ILoggingEvent> EVENTOS = new ListAppender<>();
    static volatile boolean chatFalha;
    static volatile boolean assuntoFalha;
    static volatile boolean embeddingFalha;
    static volatile boolean semTrecho;
    static final HttpServer LITELLM = subirLiteLlmFalso();

    static HttpServer subirLiteLlmFalso() {
        try {
            var servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            servidor.createContext("/v1/embeddings", troca -> {
                String pedido = new String(troca.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String vetor = Collections.nCopies(768, "0.5").stream().collect(Collectors.joining(",", "[", "]"));
                responder(troca, pedido, "application/json", embeddingFalha ? null : "{\"object\":\"list\",\"model\":\"embedding\",\"data\":[{\"object\":\"embedding\","
                        + "\"index\":0,\"embedding\":" + vetor + "}],\"usage\":{\"prompt_tokens\":2,\"total_tokens\":2}}");
            });
            servidor.createContext("/v1/chat/completions", troca -> {
                String pedido = new String(troca.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (pedido.contains("Classifique a mensagem")) {
                    responder(troca, pedido, "application/json", "{\"id\":\"c2\",\"object\":\"chat.completion\",\"created\":1,"
                            + "\"model\":\"chat\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"geral\"},"
                            + "\"finish_reason\":\"stop\"}]}");
                    return;
                }
                // Ampla: a pergunta segue pela pesquisa no documento inteiro, com mais um embedding.
                if (pedido.contains("Diga o que a pergunta pede")) {
                    responder(troca, pedido, "application/json", "{\"id\":\"c3\",\"object\":\"chat.completion\",\"created\":1,"
                            + "\"model\":\"chat\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"varias\"},"
                            + "\"finish_reason\":\"stop\"}]}");
                    return;
                }
                // Só a resposta final vem em stream; sem stream, é a procura do assunto.
                if (!pedido.contains("\"stream\":true")) {
                    PROCURAS_DO_ASSUNTO.add(String.valueOf(troca.getRequestHeaders().getFirst("traceparent")));
                    responder(troca, pedido, "application/json", assuntoFalha
                            ? null
                            : "{\"id\":\"c0\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"chat\",\"choices\":[{\"index\":0,"
                                    + "\"message\":{\"role\":\"assistant\",\"content\":\"" + ASSUNTO + "\"},\"finish_reason\":\"stop\"}]}");
                    return;
                }
                responder(troca, pedido, "text/event-stream", chatFalha
                    ? null
                    : "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"chat\",\"choices\":[{\"index\":0,"
                            + "\"delta\":{\"role\":\"assistant\",\"content\":\"" + RESPOSTA + "\"},\"finish_reason\":\"stop\"}]}\n\n"
                            + "data: [DONE]\n\n");
            });
            servidor.start();
            return servidor;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void responder(HttpExchange troca, String pedido, String tipo, String corpo) throws IOException {
        String traceparent = troca.getRequestHeaders().getFirst("traceparent");
        TRACEPARENTS.put(troca.getRequestURI().getPath(), traceparent == null ? "" : traceparent);
        // Há provedores que devolvem o pedido dentro da mensagem de erro.
        byte[] bytes = (corpo == null
                ? JsonMapper.shared().writeValueAsString(Map.of("error", Map.of("message", pedido)))
                : corpo).getBytes(StandardCharsets.UTF_8);
        troca.getResponseHeaders().add("Content-Type", corpo == null ? "application/json" : tipo);
        troca.sendResponseHeaders(corpo == null ? 400 : 200, bytes.length);
        try (var saida = troca.getResponseBody()) {
            saida.write(bytes);
        }
    }

    @DynamicPropertySource
    static void litellm(DynamicPropertyRegistry propriedades) {
        propriedades.add("gateway.litellm.base-url", () -> "http://127.0.0.1:" + LITELLM.getAddress().getPort());
    }

    @AfterAll
    static void derrubar() {
        LITELLM.stop(0);
    }

    @TestConfiguration
    static class Dubles {

        @Bean
        @Primary
        JwtDecoder decoderDeTeste() {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(TOKENS.chavePublica()).build();
            decoder.setJwtValidator(ValidadorDeJwt.para(TokensDeTeste.EMISSOR, TokensDeTeste.AUDIENCIA));
            return decoder;
        }

        /** No lugar do pgvector; o embedding da pergunta é o de verdade. */
        @Bean
        @Primary
        BuscaDeTrechos buscaDuble(LiteLlmEmbeddings embeddings) {
            return (perfil, pergunta, grupos, documento, limite) -> {
                embeddings.doPerfil(perfil).embed(pergunta);
                return semTrecho ? List.of() : List.of(new Fonte("doc-1", "Título", 0, 0.9, TRECHO));
            };
        }

        /** No lugar do exportador OTLP: recebe os spans como eles sairiam do serviço. */
        @Bean
        SpanExporter spansEmMemoria() {
            return SPANS;
        }
    }

    @LocalServerPort
    int porta;

    @Autowired
    SdkTracerProvider traces;

    @BeforeEach
    void limpar() {
        EVENTOS.list.clear();
        EVENTOS.start();
        logDoLiteLlm().addAppender(EVENTOS);
        spans();
        SPANS.reset();
        TRACEPARENTS.clear();
        PROCURAS_DO_ASSUNTO.clear();
        chatFalha = false;
        assuntoFalha = false;
        embeddingFalha = false;
        semTrecho = false;
    }

    @AfterEach
    void soltarOLog() {
        logDoLiteLlm().detachAppender(EVENTOS);
    }

    private static Logger logDoLiteLlm() {
        return (Logger) LoggerFactory.getLogger("dev.gatewayllm.aicore.adapter.out.litellm");
    }

    /** O envio é em lotes; descarrega o que houver antes de ler. */
    private List<SpanData> spans() {
        traces.forceFlush().join(10, TimeUnit.SECONDS);
        return SPANS.getFinishedSpanItems();
    }

    private String chamar(HttpRequest.Builder pedido) throws Exception {
        var resposta = HttpClient.newHttpClient().send(pedido.build(), HttpResponse.BodyHandlers.ofString());
        return resposta.body();
    }

    private String perguntar() throws Exception {
        return perguntar("");
    }

    private String continuar() throws Exception {
        return perguntar(",\"history\":[{\"question\":\"" + CONVERSA + "\",\"answer\":\"" + CONVERSA + "\"}]");
    }

    private String perguntar(String conversa) throws Exception {
        return chamar(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/chat"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + TOKENS.comPapeis("analista"))
                .header("traceparent", "00-" + TRACE + "-00f067aa0ba902b7-01")
                .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"" + PERGUNTA + "\"" + conversa + "}")));
    }

    @Test
    void deveContinuarOTraceRecebidoELevaloAoLiteLlmNoEmbeddingENoChat() throws Exception {
        String corpo = perguntar();

        assertThat(corpo).contains(RESPOSTA).contains("\"traceId\":\"" + TRACE + "\"");
        assertThat(TRACEPARENTS).containsOnlyKeys("/v1/embeddings", "/v1/chat/completions");
        assertThat(TRACEPARENTS.values()).allSatisfy(t -> assertThat(t).startsWith("00-" + TRACE + "-").endsWith("-01"));
    }

    @Test
    void nenhumSpanDeveLevarTextoDePerguntaRespostaOuDocumento() throws Exception {
        perguntar();

        assertThat(spans()).isNotEmpty()
                .allSatisfy(s -> assertThat(s.getTraceId()).isEqualTo(TRACE));
        assertThat(spans().toString()).doesNotContain(PERGUNTA, TRECHO, RESPOSTA, "eyJ", "sk-teste");
    }

    @Test
    void aProcuraDoAssuntoDeveFicarNoMesmoTraceSemLevarAConversa() throws Exception {
        String corpo = continuar();

        assertThat(corpo).contains("\"subject\":\"" + ASSUNTO + "\"");
        assertThat(PROCURAS_DO_ASSUNTO).singleElement().satisfies(t -> assertThat(t).startsWith("00-" + TRACE + "-"));
        assertThat(spans()).isNotEmpty().allSatisfy(s -> assertThat(s.getTraceId()).isEqualTo(TRACE));
        assertThat(spans().toString()).doesNotContain(PERGUNTA, CONVERSA, ASSUNTO, RESPOSTA);
    }

    @Test
    void aRespostaGeralDeveFicarNoMesmoTraceSemLevarAConversa() throws Exception {
        semTrecho = true;

        assertThat(continuar()).contains(RESPOSTA, "\"origin\":\"general\"");

        assertThat(spans()).isNotEmpty().allSatisfy(s -> assertThat(s.getTraceId()).isEqualTo(TRACE));
        assertThat(spans().toString()).doesNotContain(PERGUNTA, CONVERSA, ASSUNTO, RESPOSTA);
    }

    @Test
    void aFalhaNaProcuraDoAssuntoDeveAparecerNoTraceENaoNaResposta() throws Exception {
        assuntoFalha = true;

        assertThat(continuar()).contains(RESPOSTA).contains("\"subject\":null");

        assertThat(PROCURAS_DO_ASSUNTO).hasSize(1);
        assertThat(spans()).filteredOn(s -> s.getStatus().getStatusCode() == StatusCode.ERROR).isNotEmpty();
        assertThat(spans().toString()).doesNotContain(PERGUNTA, CONVERSA, "exception.message");
    }

    /** A mensagem de uma exceção pode repetir o pedido; no span fica só o tipo do erro. */
    @Test
    void oErroDoModeloDeveMarcarOSpanSemLevarAMensagem() throws Exception {
        chatFalha = true;
        try {
            perguntar();
        } catch (IOException streamInterrompido) {
            // A conexão fecha sem o evento final.
        }

        assertThat(spans()).filteredOn(s -> s.getStatus().getStatusCode() == StatusCode.ERROR).isNotEmpty();
        assertThat(spans().stream().flatMap(s -> s.getEvents().stream()).map(Object::toString))
                .anySatisfy(e -> assertThat(e).contains("exception.type"));
        assertThat(spans().toString()).doesNotContain(PERGUNTA, "exception.message", "exception.stacktrace");
    }

    @Test
    void oErroDoChatDeveIrAoLogComTipoStatusETraceSemOPedido(CapturedOutput log) throws Exception {
        chatFalha = true;

        assertThat(ateInterromper(this::continuar)).doesNotContain("event:final");

        conferirLog(log, "chat");
    }

    @Test
    void oErroDoEmbeddingDaPerguntaDeveIrAoLogSemOPedido(CapturedOutput log) throws Exception {
        embeddingFalha = true;

        assertThat(ateInterromper(this::perguntar)).doesNotContain("event:final");

        conferirLog(log, "embedding da pergunta");
    }

    @Test
    void oErroDoEmbeddingDaIngestaoDeveIrAoLogSemOPedido(CapturedOutput log) throws Exception {
        embeddingFalha = true;

        assertThat(enviarDocumento()).doesNotContain(TRECHO);

        conferirLog(log, "embedding da ingestão");
    }

    @Test
    void aFalhaNaProcuraDoAssuntoDeveIrAoLogSemAConversa(CapturedOutput log) throws Exception {
        assuntoFalha = true;

        assertThat(continuar()).contains(RESPOSTA);

        conferirLog(log, "assunto da pergunta");
    }

    /** Uma linha só tem de bastar para investigar: a chamada, o tipo do erro, o status e o trace. */
    private static void conferirLog(CapturedOutput log, String chamada) {
        assertThat(EVENTOS.list).singleElement().satisfies(evento -> {
            assertThat(evento.getFormattedMessage()).contains(chamada + ":", "BadRequestException", "HTTP 400");
            // Do evento, e não da linha: o formato da linha é o do primeiro contexto que a JVM subiu.
            assertThat(evento.getMDCPropertyMap()).containsEntry("traceId", TRACE);
        });
        assertThat(log.getAll()).doesNotContain(PERGUNTA, TRECHO, CONVERSA, ASSUNTO);
    }

    private interface Chamada {
        String fazer() throws Exception;
    }

    /** O stream interrompido pode chegar como erro de leitura. */
    private static String ateInterromper(Chamada chamada) throws Exception {
        try {
            return chamada.fazer();
        } catch (IOException streamInterrompido) {
            return "";
        }
    }

    private String enviarDocumento() throws Exception {
        String corpo = "--f\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.txt\"\r\nContent-Type: text/plain\r\n\r\n"
                + TRECHO + "\r\n--f\r\nContent-Disposition: form-data; name=\"accessGroup\"\r\n\r\npublico\r\n--f--\r\n";
        return chamar(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/documents"))
                .header("Content-Type", "multipart/form-data; boundary=f")
                .header("Authorization", "Bearer " + TOKENS.comPapeis("analista"))
                .header("traceparent", "00-" + TRACE + "-00f067aa0ba902b7-01")
                .POST(HttpRequest.BodyPublishers.ofString(corpo)));
    }

    @Test
    void aChecagemDeSaudeNaoDeveGerarTrace() throws Exception {
        // Sem banco no teste, o status é DOWN; o que importa é a requisição.
        assertThat(chamar(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/actuator/health")))).contains("status");

        assertThat(spans()).isEmpty();
    }
}
