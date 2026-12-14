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
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code POST /chat}: responde em SSE, com um evento {@code delta} por trecho de texto e um
 * evento {@code done} no fim. Se o modelo falhar, a conexão fecha sem {@code done}.
 */
@RestController
class ChatController {

    private static final long TEMPO_MAXIMO_MS = Duration.ofMinutes(5).toMillis();

    private final Conversar conversar;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    ChatController(Conversar conversar) {
        this.conversar = conversar;
    }

    record Pergunta(@NotBlank String question) {}

    @PostMapping(path = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter chat(@Valid @RequestBody Pergunta pergunta, @AuthenticationPrincipal Jwt jwt) {
        Solicitante solicitante = SolicitanteDoJwt.converter(jwt);
        var emitter = new SseEmitter(TEMPO_MAXIMO_MS);
        executor.execute(() -> {
            try {
                conversar.executar(solicitante, pergunta.question(), trecho -> enviar(emitter, "delta", Map.of("text", trecho)));
                enviar(emitter, "done", Map.of());
                emitter.complete();
            } catch (RuntimeException e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    private static void enviar(SseEmitter emitter, String evento, Object dados) {
        try {
            emitter.send(SseEmitter.event().name(evento).data(dados, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
