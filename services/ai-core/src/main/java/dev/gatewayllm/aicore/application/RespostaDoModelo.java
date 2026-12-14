package dev.gatewayllm.aicore.application;

/** O que o modelo informa no fim do stream: o nome do modelo e o uso de tokens. */
public record RespostaDoModelo(String modelo, Uso uso) {}
