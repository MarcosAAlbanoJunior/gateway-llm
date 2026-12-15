package dev.gatewayllm.aicore.adapter.out.pgvector;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adapter do pgvector contra um Postgres real, com a mesma imagem do compose e as migrações do
 * Flyway (ADR-0016). O modelo de embedding é um dublê determinístico.
 */
@Testcontainers
class PgVectorTrechosIT {

    static final int DIMENSAO = 4;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18").asCompatibleSubstituteFor("postgres"));

    static JdbcTemplate jdbc;

    @BeforeAll
    static void migrar() {
        var ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        Flyway.configure()
                .dataSource(ds)
                .placeholders(Map.of("embedding_dimension", String.valueOf(DIMENSAO)))
                .load()
                .migrate();
        jdbc = new JdbcTemplate(ds);
    }

    @BeforeEach
    void limpar() {
        jdbc.update("DELETE FROM vector_store");
    }

    final EmbeddingsFalsos ingestao = new EmbeddingsFalsos(DIMENSAO);

    @Test
    void deveGravarOTextoOEmbeddingEOsMetadadosDeCadaTrecho() {
        var agora = Instant.parse("2026-12-14T12:00:00Z");
        var adapter = new PgVectorTrechos(jdbc, DIMENSAO, ingestao);

        adapter.gravar(List.of(
                new TrechoDeDocumento("doc-1", "Bônus 2027", 0, GrupoDeAcesso.GESTORES, "sub-gestor", agora, "meta de [CPF_1]"),
                new TrechoDeDocumento("doc-1", "Bônus 2027", 1, GrupoDeAcesso.GESTORES, "sub-gestor", agora, "segundo trecho")));

        var linhas = jdbc.queryForList(
                "SELECT content, metadata::text AS metadata, vector_dims(embedding) AS dims FROM vector_store"
                        + " ORDER BY (metadata->>'chunk_index')::int");
        assertThat(linhas).hasSize(2);
        assertThat(linhas.getFirst().get("content")).isEqualTo("meta de [CPF_1]");
        assertThat(linhas.getFirst().get("dims")).isEqualTo(DIMENSAO);
        var metadados = JsonMapper.shared().readTree((String) linhas.getFirst().get("metadata"));
        assertThat(metadados.get("document_id").asString()).isEqualTo("doc-1");
        assertThat(metadados.get("title").asString()).isEqualTo("Bônus 2027");
        assertThat(metadados.get("chunk_index").asInt()).isZero();
        assertThat(metadados.get("access_group").asString()).isEqualTo("gestores");
        assertThat(metadados.get("uploaded_by").asString()).isEqualTo("sub-gestor");
        assertThat(metadados.get("uploaded_at").asString()).isEqualTo("2026-12-14T12:00:00Z");
        assertThat(ingestao.textosRecebidos).containsExactlyInAnyOrder("meta de [CPF_1]", "segundo trecho");
    }
}
