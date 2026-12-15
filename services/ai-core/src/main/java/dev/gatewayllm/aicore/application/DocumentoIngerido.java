package dev.gatewayllm.aicore.application;

/** Resposta da ingestão (§5.1, passo 4): o id do documento e quantos trechos foram gravados. */
public record DocumentoIngerido(String idDoDocumento, int trechos) {}
