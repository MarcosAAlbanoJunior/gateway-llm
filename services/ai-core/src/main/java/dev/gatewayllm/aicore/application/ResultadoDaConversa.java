package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import java.util.List;
import java.util.Optional;

/**
 * Fim de uma conversa: o que vai no evento final do {@code POST /chat} (§5.3), menos o trace.
 *
 * @param uso tokens da resposta; as chamadas que acham o assunto e o tipo da pergunta não entram
 * @param assunto o assunto que faltava na pergunta (ADR-0021); vazio se nada faltava
 */
public record ResultadoDaConversa(
        String modelo,
        String versaoDoPrompt,
        Uso uso,
        List<Fonte> fontes,
        boolean respondidaSemModelo,
        boolean servidaDoCache,
        Optional<String> assunto,
        OrigemDaResposta origem) {

    public ResultadoDaConversa {
        fontes = List.copyOf(fontes);
    }
}
