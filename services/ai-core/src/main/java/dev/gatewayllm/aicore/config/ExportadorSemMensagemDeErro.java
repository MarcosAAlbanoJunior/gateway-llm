package dev.gatewayllm.aicore.config;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.DelegatingSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;

/**
 * Tira dos spans a mensagem e a pilha das exceções antes de saírem do serviço: o banco e os provedores
 * repetem nelas o que receberam, e isso pode ser texto de pergunta ou de documento (ADR-0019). Fica o
 * tipo da exceção.
 */
final class ExportadorSemMensagemDeErro implements SpanExporter {

    private static final AttributeKey<String> TIPO = AttributeKey.stringKey("exception.type");

    private final SpanExporter destino;

    ExportadorSemMensagemDeErro(SpanExporter destino) {
        this.destino = destino;
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> spans) {
        return destino.export(spans.stream().<SpanData>map(SemMensagem::new).toList());
    }

    @Override
    public CompletableResultCode flush() {
        return destino.flush();
    }

    @Override
    public CompletableResultCode shutdown() {
        return destino.shutdown();
    }

    private static final class SemMensagem extends DelegatingSpanData {

        SemMensagem(SpanData span) {
            super(span);
        }

        @Override
        public StatusData getStatus() {
            return StatusData.create(super.getStatus().getStatusCode(), "");
        }

        @Override
        public List<EventData> getEvents() {
            return super.getEvents().stream().map(SemMensagem::soOTipo).toList();
        }

        private static EventData soOTipo(EventData evento) {
            if (!evento.getName().equals("exception")) {
                return evento;
            }
            String tipo = evento.getAttributes().get(TIPO);
            return EventData.create(
                    evento.getEpochNanos(), "exception", tipo == null ? Attributes.empty() : Attributes.of(TIPO, tipo));
        }
    }
}
