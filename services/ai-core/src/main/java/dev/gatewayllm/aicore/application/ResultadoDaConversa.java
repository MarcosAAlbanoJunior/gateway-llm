package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import java.util.List;

/** Fim de uma conversa: o que vai no evento final do {@code POST /chat} (§5.3), menos o trace. */
public record ResultadoDaConversa(
        String modelo,
        String versaoDoPrompt,
        Uso uso,
        List<Fonte> fontes,
        boolean respondidaSemModelo,
        boolean servidaDoCache) {

    public ResultadoDaConversa {
        fontes = List.copyOf(fontes);
    }
}
