package dev.gatewayllm.aicore.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Pedaço de um documento ingerido, já mascarado (ADR-0015), com os metadados gravados no pgvector
 * (§5.1): {@code document_id}, {@code title}, {@code chunk_index}, {@code access_group},
 * {@code uploaded_by} (o {@code sub}, ADR-0011) e {@code uploaded_at}.
 */
public record TrechoDeDocumento(
        String idDoDocumento,
        String titulo,
        int indice,
        GrupoDeAcesso grupo,
        String enviadoPor,
        Instant enviadoEm,
        String texto) {

    public TrechoDeDocumento {
        Objects.requireNonNull(idDoDocumento, "idDoDocumento");
        Objects.requireNonNull(titulo, "titulo");
        Objects.requireNonNull(grupo, "grupo");
        Objects.requireNonNull(enviadoPor, "enviadoPor");
        Objects.requireNonNull(enviadoEm, "enviadoEm");
        Objects.requireNonNull(texto, "texto");
    }
}
