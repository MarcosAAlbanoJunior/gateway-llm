package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import java.util.List;
import java.util.Optional;

/**
 * Fim de uma conversa: o que vai no evento final do {@code POST /chat} (§5.3), menos o trace.
 *
 * @param uso tokens da resposta; a chamada que acha o assunto não entra
 * @param assunto o que foi posto antes da pergunta para entendê-la (ADR-0020); vazio se nada faltava
 */
public record ResultadoDaConversa(
        String modelo,
        String versaoDoPrompt,
        Uso uso,
        List<Fonte> fontes,
        boolean respondidaSemModelo,
        boolean servidaDoCache,
        Optional<String> assunto) {

    public ResultadoDaConversa {
        fontes = List.copyOf(fontes);
    }
}
