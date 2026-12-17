package dev.gatewayllm.aicore.application;

/** Do que trata a mensagem do usuário (ADR-0023). Na dúvida, vale {@link #EMPRESA}. */
public enum TipoDaPergunta {
    /** Sobre a empresa, o trabalho, pessoas ou documentos internos: só os documentos respondem. */
    EMPRESA,
    /** Teria a mesma resposta em qualquer lugar: o modelo responde com o que sabe. */
    GERAL,
    /** Cumprimento, agradecimento ou pergunta sobre o próprio assistente. */
    CONVERSA
}
