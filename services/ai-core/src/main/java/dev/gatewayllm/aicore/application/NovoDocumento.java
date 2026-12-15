package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import java.io.InputStream;
import java.util.Objects;

/** Documento enviado para ingestão: título, grupo de acesso escolhido e o arquivo como chegou. */
public record NovoDocumento(String titulo, GrupoDeAcesso grupo, String nomeDoArquivo, InputStream conteudo) {

    public NovoDocumento {
        Objects.requireNonNull(titulo, "titulo");
        Objects.requireNonNull(grupo, "grupo");
        Objects.requireNonNull(nomeDoArquivo, "nomeDoArquivo");
        Objects.requireNonNull(conteudo, "conteudo");
    }
}
