package dev.gatewayllm.aicore.domain;

import java.util.Arrays;
import java.util.Optional;

/** Grupo de acesso de um documento; é o filtro da busca (ADR-0005, ADR-0010). */
public enum GrupoDeAcesso {
    PUBLICO("publico"),
    ANALISTAS("analistas"),
    GESTORES("gestores");

    private final String nome;

    GrupoDeAcesso(String nome) {
        this.nome = nome;
    }

    /** Nome gravado nos metadados do chunk ({@code access_group}). */
    public String nome() {
        return nome;
    }

    /** O grupo cujo {@link #nome()} é o dado, se existir. */
    public static Optional<GrupoDeAcesso> doNome(String nome) {
        return Arrays.stream(values()).filter(g -> g.nome.equals(nome)).findFirst();
    }
}
