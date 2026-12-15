package dev.gatewayllm.aicore.adapter.out.pgvector;

import dev.gatewayllm.aicore.application.RepositorioDeTrechos;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Trechos no pgvector pelo {@code PgVectorStore} do Spring AI (ADR-0004). O schema vem do Flyway
 * (ADR-0016), por isso o store não cria nada. Ao gravar, o embedding usa o modelo da chave
 * {@code ingestao} (ADR-0014).
 */
public final class PgVectorTrechos implements RepositorioDeTrechos {

    private final VectorStore ingestao;

    public PgVectorTrechos(JdbcTemplate jdbc, int dimensao, EmbeddingModel embeddingsDaIngestao) {
        this.ingestao = store(jdbc, dimensao, embeddingsDaIngestao);
    }

    private static VectorStore store(JdbcTemplate jdbc, int dimensao, EmbeddingModel embeddings) {
        return PgVectorStore.builder(jdbc, embeddings)
                .dimensions(dimensao)
                .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                .initializeSchema(false)
                .build();
    }

    @Override
    public void gravar(List<TrechoDeDocumento> trechos) {
        if (trechos.isEmpty()) {
            return;
        }
        ingestao.add(trechos.stream().map(PgVectorTrechos::documento).toList());
    }

    private static Document documento(TrechoDeDocumento t) {
        Map<String, Object> metadados = new LinkedHashMap<>();
        metadados.put(Metadados.DOCUMENT_ID, t.idDoDocumento());
        metadados.put(Metadados.TITLE, t.titulo());
        metadados.put(Metadados.CHUNK_INDEX, t.indice());
        metadados.put(Metadados.ACCESS_GROUP, t.grupo().nome());
        metadados.put(Metadados.UPLOADED_BY, t.enviadoPor());
        metadados.put(Metadados.UPLOADED_AT, t.enviadoEm().toString());
        return Document.builder().text(t.texto()).metadata(metadados).build();
    }

    /** Chaves do JSON de metadados de cada trecho (§5.1). */
    static final class Metadados {
        static final String DOCUMENT_ID = "document_id";
        static final String TITLE = "title";
        static final String CHUNK_INDEX = "chunk_index";
        static final String ACCESS_GROUP = "access_group";
        static final String UPLOADED_BY = "uploaded_by";
        static final String UPLOADED_AT = "uploaded_at";

        private Metadados() {}
    }
}
