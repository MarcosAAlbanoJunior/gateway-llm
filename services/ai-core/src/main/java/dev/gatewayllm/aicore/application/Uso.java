package dev.gatewayllm.aicore.application;

/** Tokens consumidos numa chamada ao modelo, como o LiteLLM informou. */
public record Uso(long tokensDeEntrada, long tokensDeSaida) {}
