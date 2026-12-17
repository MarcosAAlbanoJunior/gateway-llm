package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Perfil;

/** Porta de saída que diz do que trata a pergunta (ADR-0023). */
public interface ClassificadorDePergunta {

    /** @param pergunta já mascarada e com o assunto da conversa na frente, se faltava */
    TipoDaPergunta classificar(Perfil perfil, String pergunta);
}
