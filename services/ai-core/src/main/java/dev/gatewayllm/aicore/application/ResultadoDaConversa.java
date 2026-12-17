package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import java.util.List;
import java.util.Optional;

/**
 * Fim de uma conversa: o que vai no evento final do {@code POST /chat} (§5.3), menos o trace.
 *
 * @param uso tokens da resposta; as chamadas que acham o assunto e o tipo da pergunta não entram
 * @param fontes os trechos que a resposta citou, na ordem dos números do texto (ADR-0025); vai à tela
 * @param recuperados todos os que a busca trouxe, também os que ficaram abaixo do score mínimo, para a auditoria (#34)
 * @param incompleta a pergunta pedia um documento inteiro, e um limite da pesquisa impediu de lê-lo (ADR-0026)
 * @param assunto o assunto que faltava na pergunta (ADR-0021); vazio se nada faltava
 */
public record ResultadoDaConversa(
        String modelo,
        String versaoDoPrompt,
        Uso uso,
        List<Fonte> fontes,
        List<Fonte> recuperados,
        boolean respondidaSemModelo,
        boolean servidaDoCache,
        boolean incompleta,
        Optional<String> assunto,
        OrigemDaResposta origem) {

    public ResultadoDaConversa {
        fontes = List.copyOf(fontes);
        recuperados = List.copyOf(recuperados);
    }
}
