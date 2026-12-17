package dev.gatewayllm.aicore.adapter.out.pgvector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.offset;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.ai.embedding.EmbeddingModel;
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
    static String metadadosDoTrechoAntigo;

    /**
     * Como no compose (infra/postgres/init): o superusuário cria o usuário e o banco aicore e a
     * extensão; as migrações rodam como o dono do banco, sem privilégio de superusuário.
     */
    @BeforeAll
    static void migrar() {
        var superusuario = new JdbcTemplate(dataSource(POSTGRES.getDatabaseName(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        superusuario.execute("CREATE ROLE aicore LOGIN PASSWORD 'aicore'");
        superusuario.execute("CREATE DATABASE aicore OWNER aicore");
        new JdbcTemplate(dataSource("aicore", POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE EXTENSION IF NOT EXISTS vector");
        var ds = dataSource("aicore", "aicore", "aicore");
        // Uma migração por vez, cada uma numa conexão nova, como acontece entre versões do ai-core.
        jdbc = new JdbcTemplate(ds);
        for (MigrationInfo pendente : flyway(ds, null).info().pending()) {
            if (pendente.getVersion().equals(MigrationVersion.fromVersion("3"))) {
                jdbc.update("INSERT INTO vector_store (content, metadata, embedding)"
                        + " VALUES ('antigo', '{\"document_id\": \"doc-antigo\"}', '[1,0,0,0]')");
            }
            flyway(ds, pendente.getVersion()).migrate();
        }
        metadadosDoTrechoAntigo = jdbc.queryForObject("SELECT metadata::text FROM vector_store", String.class);
    }

    static Flyway flyway(PGSimpleDataSource ds, MigrationVersion ate) {
        var config = Flyway.configure()
                .dataSource(ds)
                .placeholders(Map.of("embedding_dimension", String.valueOf(DIMENSAO)));
        return (ate == null ? config : config.target(ate)).load();
    }

    static PGSimpleDataSource dataSource(String banco, String usuario, String senha) {
        var ds = new PGSimpleDataSource();
        ds.setServerNames(new String[] {POSTGRES.getHost()});
        ds.setPortNumbers(new int[] {POSTGRES.getMappedPort(5432)});
        ds.setDatabaseName(banco);
        ds.setUser(usuario);
        ds.setPassword(senha);
        return ds;
    }

    /** TRUNCATE, não DELETE: entradas mortas no HNSW, sem VACUUM, cortam caminhos do grafo entre testes. */
    @BeforeEach
    void limpar() {
        jdbc.execute("TRUNCATE vector_store");
    }

    static final Instant AGORA = Instant.parse("2026-12-14T12:00:00Z");
    static final String PERGUNTA = "qual a meta de bônus?";

    final EmbeddingsFalsos ingestao = new EmbeddingsFalsos(DIMENSAO);
    final EmbeddingsFalsos doAnalista = new EmbeddingsFalsos(DIMENSAO);
    final EmbeddingsFalsos doGestor = new EmbeddingsFalsos(DIMENSAO);

    PgVectorTrechos adapter() {
        return adapter("modelo-atual");
    }

    PgVectorTrechos adapter(String modelo) {
        var porPerfil = new EnumMap<Perfil, EmbeddingModel>(Perfil.class);
        porPerfil.put(Perfil.ANALISTA, doAnalista);
        porPerfil.put(Perfil.GESTOR, doGestor);
        return new PgVectorTrechos(jdbc, DIMENSAO, modelo, ingestao, porPerfil);
    }

    static TrechoDeDocumento trecho(String doc, GrupoDeAcesso grupo, int indice, String texto) {
        return new TrechoDeDocumento(doc, "titulo de " + doc, indice, grupo, "sub", AGORA, texto);
    }

    /**
     * Um trecho por grupo. O de gestores tem exatamente o vetor da pergunta, o de analistas fica perto
     * e o público, longe.
     */
    void gravarUmTrechoPorGrupo() {
        for (var e : List.of(ingestao, doAnalista, doGestor)) {
            e.fixar("meta de bônus da diretoria", 1, 0, 0, 0)
                    .fixar("meta de vendas dos analistas", 0.9f, 0.1f, 0, 0)
                    .fixar("horário do refeitório", 0.1f, 0, 1, 0)
                    .fixar(PERGUNTA, 1, 0, 0, 0);
        }
        adapter().gravar(List.of(
                trecho("doc-gestores", GrupoDeAcesso.GESTORES, 0, "meta de bônus da diretoria"),
                trecho("doc-analistas", GrupoDeAcesso.ANALISTAS, 2, "meta de vendas dos analistas"),
                trecho("doc-publico", GrupoDeAcesso.PUBLICO, 0, "horário do refeitório")));
    }

    @Test
    void deveGravarOTextoOEmbeddingEOsMetadadosDeCadaTrecho() {
        var agora = Instant.parse("2026-12-14T12:00:00Z");
        var adapter = adapter();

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
        assertThat(metadados.get("embedding_model").asString()).isEqualTo("modelo-atual");
        assertThat(ingestao.textosRecebidos).containsExactlyInAnyOrder("meta de [CPF_1]", "segundo trecho");
    }

    @Test
    void oAnalistaNuncaRecebeTrechoDeGestoresNemQuandoEleEOMaisParecido() {
        gravarUmTrechoPorGrupo();

        List<Fonte> fontes = adapter().buscar(Perfil.ANALISTA, PERGUNTA, Perfil.ANALISTA.gruposDeAcesso(), Optional.empty(), 10);

        assertThat(fontes).extracting(Fonte::idDoDocumento).containsExactly("doc-analistas", "doc-publico");
    }

    @Test
    void oGestorRecebeTrechosDosTresGruposDoMaisParecidoAoMenos() {
        gravarUmTrechoPorGrupo();

        List<Fonte> fontes = adapter().buscar(Perfil.GESTOR, PERGUNTA, Perfil.GESTOR.gruposDeAcesso(), Optional.empty(), 10);

        assertThat(fontes).extracting(Fonte::idDoDocumento).containsExactly("doc-gestores", "doc-analistas", "doc-publico");
        assertThat(fontes.getFirst()).satisfies(f -> {
            assertThat(f.titulo()).isEqualTo("titulo de doc-gestores");
            assertThat(f.indiceDoTrecho()).isZero();
            assertThat(f.trecho()).isEqualTo("meta de bônus da diretoria");
            assertThat(f.score()).isCloseTo(1.0, offset(1e-6));
        });
        assertThat(fontes.get(1).indiceDoTrecho()).isEqualTo(2);
        assertThat(fontes.get(1).score()).isLessThan(fontes.getFirst().score());
    }

    /**
     * Com o índice HNSW, o filtro por grupo roda sobre os candidatos do índice (hnsw.ef_search, 40 por
     * padrão). Sem a varredura iterativa, 60 trechos de gestores mais parecidos esgotariam os
     * candidatos e o analista ficaria sem nada.
     */
    @Test
    void oAnalistaRecebeOTrechoPermitidoMesmoComMuitosTrechosDeGestoresMaisParecidosPeloIndice() {
        var trechos = new java.util.ArrayList<TrechoDeDocumento>();
        for (int i = 0; i < 60; i++) {
            String texto = "trecho de gestores " + i;
            ingestao.fixar(texto, 1, i * 0.001f, 0, 0);
            trechos.add(trecho("doc-gestores", GrupoDeAcesso.GESTORES, i, texto));
        }
        ingestao.fixar("trecho de analistas", 0.5f, 0.5f, 0, 0);
        trechos.add(trecho("doc-analistas", GrupoDeAcesso.ANALISTAS, 0, "trecho de analistas"));
        doAnalista.fixar(PERGUNTA, 1, 0, 0, 0);
        adapter().gravar(trechos);
        // Desliga a varredura sequencial nas próximas conexões, para a busca passar pelo índice HNSW.
        jdbc.execute("ALTER DATABASE aicore SET enable_seqscan = off");
        try {
            List<Fonte> fontes = adapter().buscar(Perfil.ANALISTA, PERGUNTA, Perfil.ANALISTA.gruposDeAcesso(), Optional.empty(), 3);

            assertThat(fontes).extracting(Fonte::idDoDocumento).containsExactly("doc-analistas");
        } finally {
            jdbc.execute("ALTER DATABASE aicore RESET enable_seqscan");
        }
    }

    /** Até a V3, o único modelo padrão era o nomic-embed-text; com a etiqueta, voltar a ele acha o trecho. */
    @Test
    void aMigracaoDeveEtiquetarOsTrechosAntigosComOModeloQueOsGerou() {
        var metadados = JsonMapper.shared().readTree(metadadosDoTrechoAntigo);

        assertThat(metadados.get("embedding_model").asString()).isEqualTo("nomic-embed-text");
        assertThat(metadados.get("document_id").asString()).isEqualTo("doc-antigo");
    }

    /** A etiqueta leva o prefixo do trecho (ADR-0018), com os caracteres que ele tiver. */
    @Test
    void deveAceitarEtiquetaComAspasEBarras() {
        for (var e : List.of(ingestao, doGestor)) {
            e.fixar("regra", 1, 0, 0, 0).fixar(PERGUNTA, 1, 0, 0, 0);
        }
        var adapter = adapter("modelo [título: 'a' \"b\" \\ | texto: ]");
        adapter.gravar(List.of(trecho("doc-1", GrupoDeAcesso.GESTORES, 0, "regra")));

        assertThat(adapter.buscar(Perfil.GESTOR, PERGUNTA, Perfil.GESTOR.gruposDeAcesso(), Optional.empty(), 3)).hasSize(1);
    }

    /** Vetores de modelos diferentes não são comparáveis, mesmo com a mesma dimensão. */
    @Test
    void naoDeveDevolverTrechoGravadoComOutroModeloDeEmbedding() {
        gravarUmTrechoPorGrupo();
        jdbc.update("UPDATE vector_store SET metadata = metadata - 'embedding_model' WHERE metadata->>'document_id' = 'doc-publico'");

        assertThat(adapter("modelo-novo").buscar(Perfil.GESTOR, PERGUNTA, Perfil.GESTOR.gruposDeAcesso(), Optional.empty(), 10)).isEmpty();
        assertThat(adapter().buscar(Perfil.GESTOR, PERGUNTA, Perfil.GESTOR.gruposDeAcesso(), Optional.empty(), 10))
                .extracting(Fonte::idDoDocumento).containsExactly("doc-gestores", "doc-analistas");
    }

    /** O driver põe os valores do INSERT na mensagem; ela iria para o log e para o trace (ADR-0019). */
    @Test
    void aFalhaAoGravarNaoDeveLevarOTextoDoTrecho() {
        ingestao.fixar("texto-secreto", 1, 0, 0);

        assertThatThrownBy(() -> adapter().gravar(List.of(trecho("doc-1", GrupoDeAcesso.GESTORES, 0, "texto-secreto"))))
                .hasMessageContaining("gravar")
                .satisfies(e -> {
                    var pilha = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(pilha));
                    assertThat(pilha.toString()).doesNotContain("texto-secreto");
                });
    }

    @Test
    void deveTrazerSoOsTrechosDoDocumentoESemFurarOGrupo() {
        gravarUmTrechoPorGrupo();
        String deGestores = adapter().buscar(Perfil.GESTOR, PERGUNTA, Set.of(GrupoDeAcesso.GESTORES), Optional.empty(), 1)
                .getFirst().idDoDocumento();

        assertThat(adapter().buscar(Perfil.GESTOR, PERGUNTA, Perfil.GESTOR.gruposDeAcesso(), Optional.of(deGestores), 10))
                .extracting(Fonte::idDoDocumento).containsOnly(deGestores);
        assertThat(adapter().buscar(Perfil.ANALISTA, PERGUNTA, Perfil.ANALISTA.gruposDeAcesso(), Optional.of(deGestores), 10))
                .as("saber o id não dá acesso").isEmpty();
    }

    @Test
    void deveRespeitarOTopK() {
        gravarUmTrechoPorGrupo();

        assertThat(adapter().buscar(Perfil.GESTOR, PERGUNTA, Perfil.GESTOR.gruposDeAcesso(), Optional.empty(), 1))
                .extracting(Fonte::idDoDocumento).containsExactly("doc-gestores");
    }

    @Test
    void deveGerarOEmbeddingDaPerguntaComOModeloDoPerfil() {
        gravarUmTrechoPorGrupo();
        ingestao.textosRecebidos.clear();

        adapter().buscar(Perfil.ANALISTA, PERGUNTA, Perfil.ANALISTA.gruposDeAcesso(), Optional.empty(), 3);

        assertThat(doAnalista.textosRecebidos).containsExactly(PERGUNTA);
        assertThat(doGestor.textosRecebidos).isEmpty();
        assertThat(ingestao.textosRecebidos).isEmpty();
    }

    @Test
    void deveRecusarBuscaSemGrupos() {
        assertThatThrownBy(() -> adapter().buscar(Perfil.GESTOR, PERGUNTA, Set.of(), Optional.empty(), 3))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
