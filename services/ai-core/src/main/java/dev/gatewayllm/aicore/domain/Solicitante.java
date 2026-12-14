package dev.gatewayllm.aicore.domain;

import java.util.Objects;

/** Quem faz a requisição: o {@code sub} do token e o perfil (ADR-0009). */
public record Solicitante(String sub, Perfil perfil) {

    public Solicitante {
        Objects.requireNonNull(sub, "sub");
        Objects.requireNonNull(perfil, "perfil");
    }
}
