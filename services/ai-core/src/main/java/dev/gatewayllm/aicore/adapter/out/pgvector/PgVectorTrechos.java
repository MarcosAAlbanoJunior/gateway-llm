package dev.gatewayllm.aicore.adapter.out.pgvector;

import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.application.RepositorioDeTrechos;
import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Trechos no pgvector pelo {@code PgVectorStore} do Spring AI (ADR-0004). O schema vem do Flyway
 * (ADR-0016), por isso o store não cria nada. Um store por chave do LiteLLM, todos na mesma tabela:
 * ao gravar, o embedding usa a chave {@code ingestao}; ao buscar, a do perfil (ADR-0014). A busca
 * filtra por {@code access_group} na mesma query da similaridade (ADR-0005).
 */
public final class PgVectorTrechos implements RepositorioDeTrechos, BuscaDeTrechos {

    private final VectorStore ingestao;
    private final Map<Perfil, VectorStore> porPerfil = new EnumMap<>(Perfil.class);

    public PgVectorTrechos(
            JdbcTemplate jdbc, int dimensao, EmbeddingModel embeddingsDaIngestao, Map<Perfil, EmbeddingModel> embeddingsPorPerfil) {
        this.ingestao = store(jdbc, dimensao, embeddingsDaIngestao);
        for (Perfil perfil : Perfil.values()) {
            EmbeddingModel modelo = embeddingsPorPerfil.get(perfil);
            if (modelo == null) {
                throw new IllegalArgumentException("sem modelo de embedding para o perfil " + perfil.papel());
            }
            porPerfil.put(perfil, store(jdbc, dimensao, modelo));
        }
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

    @Override
    public List<Fonte> buscar(Perfil perfil, String pergunta, Set<GrupoDeAcesso> grupos, int topK) {
        if (grupos.isEmpty()) {
            throw new IllegalArgumentException("a busca exige ao menos um grupo de acesso");
        }
        Object[] nomes = grupos.stream().map(GrupoDeAcesso::nome).sorted().toArray();
        var pedido = SearchRequest.builder()
                .query(pergunta)
                .topK(topK)
                .similarityThresholdAll()
                .filterExpression(new FilterExpressionBuilder().in(Metadados.ACCESS_GROUP, nomes).build())
                .build();
        return porPerfil.get(perfil).similaritySearch(pedido).stream().map(PgVectorTrechos::fonte).toList();
    }

    private static Fonte fonte(Document d) {
        Map<String, Object> m = d.getMetadata();
        return new Fonte(
                String.valueOf(m.get(Metadados.DOCUMENT_ID)),
                String.valueOf(m.get(Metadados.TITLE)),
                ((Number) m.get(Metadados.CHUNK_INDEX)).intValue(),
                d.getScore() == null ? 0 : d.getScore(),
                d.getText());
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
