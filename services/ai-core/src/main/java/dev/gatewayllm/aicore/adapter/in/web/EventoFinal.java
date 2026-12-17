package dev.gatewayllm.aicore.adapter.in.web;

import dev.gatewayllm.aicore.application.ResultadoDaConversa;
import dev.gatewayllm.aicore.domain.Fonte;
import java.util.List;

/**
 * JSON do evento final do {@code POST /chat} (§5.3). Os nomes são o contrato com o web: o teste de
 * contrato fixa este formato nos arquivos {@code contrato/evento-final-*.json}, e o tipo TypeScript em
 * {@code apps/web/src/contrato.ts} o espelha (ADR-0013). {@code subject} é nulo quando a pergunta foi
 * usada como veio (ADR-0021). {@code origin} diz de onde veio a resposta (ADR-0023), e
 * {@code incomplete}, que um limite da pesquisa cortou o documento (ADR-0026).
 */
record EventoFinal(
        String traceId,
        String model,
        String promptVersion,
        Usage usage,
        List<Source> sources,
        boolean answeredWithoutModel,
        boolean servedFromCache,
        boolean incomplete,
        String subject,
        String origin) {

    static final String GERAL = "general";
    static final String CONVERSA = "conversation";

    record Usage(long inputTokens, long outputTokens) {}

    record Source(String documentId, String title, int chunkIndex, double score, String excerpt) {

        static Source de(Fonte f) {
            return new Source(f.idDoDocumento(), f.titulo(), f.indiceDoTrecho(), f.score(), f.trecho());
        }
    }

    static EventoFinal de(String traceId, ResultadoDaConversa r) {
        return new EventoFinal(
                traceId,
                r.modelo(),
                r.versaoDoPrompt(),
                new Usage(r.uso().tokensDeEntrada(), r.uso().tokensDeSaida()),
                r.fontes().stream().map(Source::de).toList(),
                r.respondidaSemModelo(),
                r.servidaDoCache(),
                r.incompleta(),
                r.assunto().orElse(null),
                switch (r.origem()) {
                    case DOCUMENTOS -> "documents";
                    case GERAL -> GERAL;
                    case CONVERSA -> CONVERSA;
                    case NAO_ENCONTRADA -> "not_found";
                });
    }
}
