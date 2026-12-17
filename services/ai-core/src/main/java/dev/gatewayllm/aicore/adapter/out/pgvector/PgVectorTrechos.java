package dev.gatewayllm.aicore.adapter.out.pgvector;

import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.application.RepositorioDeTrechos;
import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Trechos no pgvector pelo {@code PgVectorStore} do Spring AI (ADR-0004). O schema vem do Flyway
 * (ADR-0016), por isso o store não cria nada. Um store por chave do LiteLLM, todos na mesma tabela:
 * ao gravar, o embedding usa a chave {@code ingestao}; ao buscar, a do perfil (ADR-0014). A busca
 * filtra por {@code access_group} na mesma query da similaridade (ADR-0005).
 *
 * <p>Cada trecho guarda a etiqueta do que gerou o vetor (o modelo e o prefixo), e a busca só vê os da
 * etiqueta em uso: vetores de modelos diferentes não são comparáveis, mesmo com a mesma dimensão (ADR-0018).
 */
public final class PgVectorTrechos implements RepositorioDeTrechos, BuscaDeTrechos {

    private final JdbcTemplate jdbc;
    private final Map<Perfil, EmbeddingModel> embeddingsPorPerfil;
    private final String etiquetaDoEmbedding;
    private final VectorStore ingestao;
    private final Map<Perfil, VectorStore> porPerfil = new EnumMap<>(Perfil.class);

    public PgVectorTrechos(
            JdbcTemplate jdbc,
            int dimensao,
            String etiquetaDoEmbedding,
            EmbeddingModel embeddingsDaIngestao,
            Map<Perfil, EmbeddingModel> embeddingsPorPerfil) {
        this.jdbc = jdbc;
        this.embeddingsPorPerfil = Map.copyOf(embeddingsPorPerfil);
        this.etiquetaDoEmbedding = etiquetaDoEmbedding;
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
        // Sem observationRegistry: o span do Spring AI levaria o texto da pergunta (ADR-0015).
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
        try {
            ingestao.add(trechos.stream().map(this::documento).toList());
        } catch (DataAccessException e) {
            // Sem a causa: o driver põe na mensagem os valores do INSERT, e ela iria para o log.
            String estado = e.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : "desconhecido";
            throw new IllegalStateException("falha ao gravar os trechos no banco: "
                    + e.getClass().getSimpleName() + ", SQLSTATE " + estado);
        }
    }

    @Override
    public List<Fonte> buscar(
            Perfil perfil, String pergunta, Set<GrupoDeAcesso> grupos, Optional<String> documento, int limite) {
        if (grupos.isEmpty()) {
            throw new IllegalArgumentException("a busca exige ao menos um grupo de acesso");
        }
        Object[] nomes = grupos.stream().map(GrupoDeAcesso::nome).sorted().toArray();
        if (documento.isPresent()) {
            return noDocumento(perfil, pergunta, nomes, documento.get(), limite);
        }
        var filtro = new FilterExpressionBuilder();
        var pedido = SearchRequest.builder()
                .query(pergunta)
                .topK(limite)
                .similarityThresholdAll()
                .filterExpression(filtro.and(
                                filtro.in(Metadados.ACCESS_GROUP, nomes),
                                filtro.eq(Metadados.EMBEDDING_MODEL, etiquetaDoEmbedding))
                        .build())
                .build();
        return porPerfil.get(perfil).similaritySearch(pedido).stream().map(PgVectorTrechos::fonte).toList();
    }

    /**
     * Busca exata: o HNSW é aproximado, e numa base grande poderia parar antes de achar todos os trechos do documento.
     * O MATERIALIZED impede o banco de usá-lo.
     */
    private List<Fonte> noDocumento(Perfil perfil, String pergunta, Object[] grupos, String documento, int limite) {
        var parametros = new ArrayList<Object>(List.of(documento, etiquetaDoEmbedding));
        parametros.addAll(List.of(grupos));
        parametros.add(Arrays.toString(embeddingsPorPerfil.get(perfil).embed(pergunta)));
        parametros.add(limite);
        return jdbc.query("""
                WITH doc AS MATERIALIZED (
                    SELECT content, metadata, embedding FROM vector_store
                    WHERE metadata ->> 'document_id' = ? AND metadata ->> 'embedding_model' = ?
                      AND metadata ->> 'access_group' IN (%s))
                SELECT metadata ->> 'document_id' AS id, metadata ->> 'title' AS title, (metadata ->> 'chunk_index')::int AS indice,
                       1 - (embedding <=> ?::vector) AS score, content
                FROM doc ORDER BY score DESC LIMIT ?
                """.formatted(String.join(", ", Collections.nCopies(grupos.length, "?"))),
                (linha, n) -> new Fonte(linha.getString("id"), linha.getString("title"), linha.getInt("indice"),
                        linha.getDouble("score"), linha.getString("content")),
                parametros.toArray());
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

    private Document documento(TrechoDeDocumento t) {
        Map<String, Object> metadados = new LinkedHashMap<>();
        metadados.put(Metadados.DOCUMENT_ID, t.idDoDocumento());
        metadados.put(Metadados.TITLE, t.titulo());
        metadados.put(Metadados.CHUNK_INDEX, t.indice());
        metadados.put(Metadados.ACCESS_GROUP, t.grupo().nome());
        metadados.put(Metadados.UPLOADED_BY, t.enviadoPor());
        metadados.put(Metadados.UPLOADED_AT, t.enviadoEm().toString());
        metadados.put(Metadados.EMBEDDING_MODEL, etiquetaDoEmbedding);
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
        static final String EMBEDDING_MODEL = "embedding_model";

        private Metadados() {}
    }
}
