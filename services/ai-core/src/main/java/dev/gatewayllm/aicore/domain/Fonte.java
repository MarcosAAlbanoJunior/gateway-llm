package dev.gatewayllm.aicore.domain;

/** Trecho de documento usado numa resposta (§5.3). A Fase 1 não tem fontes; a busca da Fase 2 as preenche. */
public record Fonte(String idDoDocumento, String titulo, int indiceDoTrecho, double score, String trecho) {}
