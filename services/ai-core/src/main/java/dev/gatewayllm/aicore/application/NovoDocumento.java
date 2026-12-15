package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import java.util.Objects;

/** Documento enviado para ingestão: título, grupo de acesso escolhido e o texto extraído. */
public record NovoDocumento(String titulo, GrupoDeAcesso grupo, String texto) {

    public NovoDocumento {
        Objects.requireNonNull(titulo, "titulo");
        Objects.requireNonNull(grupo, "grupo");
        Objects.requireNonNull(texto, "texto");
    }
}
