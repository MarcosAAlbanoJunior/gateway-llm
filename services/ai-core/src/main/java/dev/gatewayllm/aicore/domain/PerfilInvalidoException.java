package dev.gatewayllm.aicore.domain;

/** O token não tem exatamente um papel de perfil (ADR-0010). */
public final class PerfilInvalidoException extends RuntimeException {

    public PerfilInvalidoException(int papeisDePerfil) {
        super("esperado exatamente um papel de perfil, encontrados " + papeisDePerfil);
    }
}
