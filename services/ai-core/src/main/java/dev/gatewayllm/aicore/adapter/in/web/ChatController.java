package dev.gatewayllm.aicore.adapter.in.web;

import dev.gatewayllm.aicore.application.Conversar;
import dev.gatewayllm.aicore.domain.Solicitante;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import io.micrometer.context.ContextExecutorService;
import io.micrometer.context.ContextSnapshotFactory;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code POST /chat}: responde em SSE, com um evento {@code delta} por trecho de texto e o evento
 * {@code final} (§5.3) no fim. Se o modelo falhar, a conexão fecha sem {@code final}.
 */
@RestController
class ChatController {

    private static final long TEMPO_MAXIMO_MS = Duration.ofMinutes(5).toMillis();

    private final Conversar conversar;
    private final Tracer tracer;
    /** Leva a observação da requisição à virtual thread, para o resto da resposta seguir no mesmo trace. */
    private final ExecutorService executor = ContextExecutorService.wrap(
            Executors.newVirtualThreadPerTaskExecutor(), ContextSnapshotFactory.builder().build());

    ChatController(Conversar conversar, Tracer tracer) {
        this.conversar = conversar;
        this.tracer = tracer;
    }

    record Pergunta(@NotBlank String question) {}

    @PostMapping(path = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter chat(@Valid @RequestBody Pergunta pergunta, @AuthenticationPrincipal Jwt jwt) {
        Solicitante solicitante = SolicitanteDoJwt.converter(jwt);
        String traceId = traceIdAtual();
        var emitter = new SseEmitter(TEMPO_MAXIMO_MS);
        executor.execute(() -> {
            try {
                var resultado = conversar.executar(
                        solicitante, pergunta.question(), trecho -> enviar(emitter, "delta", Map.of("text", trecho)));
                enviar(emitter, "final", EventoFinal.de(traceId, resultado));
                emitter.complete();
            } catch (RuntimeException e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    private String traceIdAtual() {
        Span span = tracer.currentSpan();
        return span == null ? null : span.context().traceId();
    }

    private static void enviar(SseEmitter emitter, String evento, Object dados) {
        try {
            emitter.send(SseEmitter.event().name(evento).data(dados, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
