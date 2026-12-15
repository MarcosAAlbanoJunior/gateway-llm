package dev.gatewayllm.aicore.domain;

/** Upload para um grupo que o perfil do solicitante não enxerga (ADR-0011). */
public final class GrupoForaDoAlcanceException extends RuntimeException {

    public GrupoForaDoAlcanceException(Perfil perfil, GrupoDeAcesso grupo) {
        super("o perfil " + perfil.papel() + " não envia para o grupo " + grupo.nome());
    }
}
