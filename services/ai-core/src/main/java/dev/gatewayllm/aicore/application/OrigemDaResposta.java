package dev.gatewayllm.aicore.application;

/** De onde veio a resposta, para a tela dizer ao usuário (§5.3, ADR-0023). */
public enum OrigemDaResposta {
    DOCUMENTOS,
    GERAL,
    CONVERSA,
    /** Pergunta sobre a empresa sem trecho que sirva. */
    NAO_ENCONTRADA
}
