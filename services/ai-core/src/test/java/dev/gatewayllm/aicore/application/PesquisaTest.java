package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PesquisaTest {

    private Instant agora = Instant.parse("2026-12-17T12:00:00Z");
    private final List<String> documentosLidos = new ArrayList<>();
    private final List<Set<GrupoDeAcesso>> grupos = new ArrayList<>();

    /** Documento de {@code tamanho} trechos; o score cai do primeiro ao último. */
    private static List<Fonte> documento(String id, int tamanho) {
        return IntStream.range(0, tamanho).mapToObj(i -> trecho(id, i, 0.6 - i / 100.0)).toList();
    }

    private static Fonte trecho(String id, int indice, double score) {
        return new Fonte(id, id, indice, score, id + indice);
    }

    private Pesquisa pesquisa(LimitesDaPesquisa limites, List<Fonte> achados, List<Fonte> acervo) {
        BuscaDeTrechos busca = (perfil, pergunta, dosGrupos, documento, limite) -> {
            grupos.add(dosGrupos);
            documento.ifPresent(documentosLidos::add);
            return documento.isEmpty() ? achados : acervo.stream().filter(f -> f.idDoDocumento().equals(documento.get()))
                    .sorted(Comparator.comparingDouble(Fonte::score).reversed()).limit(limite).toList();
        };
        return new Pesquisa(busca, Perfil.ANALISTA, "p", new ParametrosDoRag(4, 0.3, "v", "", "", "", "", limites), agora, () -> agora);
    }

    private static LimitesDaPesquisa limites(int buscas, int trechos) {
        return new LimitesDaPesquisa(buscas, trechos, Duration.ofSeconds(30));
    }

    @Test
    void deveLerInteiroODocumentoQueMaisCasouEManterOsTrechosDosOutros() {
        var achados = List.of(trecho("viagens", 7, 0.5), trecho("manual", 2, 0.45), trecho("manual", 0, 0.44));
        var pesquisa = pesquisa(limites(2, 12), achados, documento("manual", 5));

        assertThat(pesquisa.ampliada(pesquisa.primeira())).extracting(Fonte::trecho)
                .containsExactly("manual0", "manual1", "manual2", "manual3", "manual4", "viagens7");
        assertThat(pesquisa.cortada()).isFalse();
        assertThat(pesquisa.recuperados()).hasSize(6);
        assertThat(grupos).hasSize(2).containsOnly(Perfil.ANALISTA.gruposDeAcesso());
    }

    @Test
    void quandoODocumentoNaoCabeDeveFicarComOsTrechosMaisParecidosEDizerQueCortou() {
        var pesquisa = pesquisa(limites(2, 4), List.of(trecho("manual", 0, 0.6), trecho("outro", 1, 0.4)), documento("manual", 9));

        assertThat(pesquisa.ampliada(pesquisa.primeira())).extracting(Fonte::trecho)
                .containsExactly("manual0", "manual1", "manual2", "outro1");
        assertThat(pesquisa.cortada()).isTrue();
    }

    @Test
    void oDocumentoQueCabeInteiroTemPrioridadeSobreOsTrechosDosOutros() {
        var achados = List.of(trecho("manual", 0, 0.8), trecho("outro", 1, 0.4), trecho("outro", 2, 0.35));
        var pesquisa = pesquisa(limites(2, 4), achados, documento("manual", 3));

        assertThat(pesquisa.ampliada(pesquisa.primeira())).extracting(Fonte::trecho)
                .containsExactly("manual0", "manual1", "manual2", "outro1");
        assertThat(pesquisa.cortada()).isFalse();
    }

    @Test
    void quandoASegundaBuscaFalhaDeveSeguirComOsTrechosAchados() {
        var achados = List.of(trecho("manual", 0, 0.6));
        BuscaDeTrechos busca = (perfil, pergunta, dosGrupos, documento, limite) -> {
            if (documento.isPresent()) {
                throw new IllegalStateException("LiteLLM fora do ar");
            }
            return achados;
        };
        var pesquisa = new Pesquisa(busca, Perfil.ANALISTA, "p",
                new ParametrosDoRag(4, 0.3, "v", "", "", "", "", limites(2, 12)), agora, () -> agora);

        assertThat(pesquisa.ampliada(pesquisa.primeira())).isEqualTo(achados);
        assertThat(pesquisa.cortada()).isTrue();
    }

    @Test
    void naSegundaBuscaOModeloForaDoArInterrompeAPergunta() {
        var foraDoAr = new ModeloFalhouException("HTTP 500", true) {};
        BuscaDeTrechos busca = (perfil, pergunta, dosGrupos, documento, limite) -> {
            throw foraDoAr;
        };
        var pesquisa = new Pesquisa(busca, Perfil.ANALISTA, "p",
                new ParametrosDoRag(4, 0.3, "v", "", "", "", "", limites(2, 12)), agora, () -> agora);

        assertThatThrownBy(() -> pesquisa.ampliada(List.of(trecho("manual", 0, 0.6)))).isSameAs(foraDoAr);
    }

    @Test
    void deveLerMaisDeUmDocumentoQuandoOLimiteDeBuscasPermite() {
        var acervo = new ArrayList<>(documento("manual", 3));
        acervo.addAll(documento("viagens", 2));
        var pesquisa = pesquisa(limites(3, 12), List.of(trecho("manual", 0, 0.6), trecho("viagens", 0, 0.5)), acervo);

        assertThat(pesquisa.ampliada(pesquisa.primeira())).hasSize(5);
        assertThat(documentosLidos).containsExactly("manual", "viagens");
    }

    @Test
    void naoDevePassarDoLimiteDeBuscas() {
        var achados = List.of(trecho("manual", 0, 0.6));
        var pesquisa = pesquisa(limites(1, 12), achados, documento("manual", 3));

        assertThat(pesquisa.ampliada(pesquisa.primeira())).isEqualTo(achados);
        assertThat(documentosLidos).isEmpty();
        assertThat(pesquisa.cortada()).isTrue();
    }

    @Test
    void naoDeveComecarUmaBuscaDepoisDoPrazo() {
        var achados = List.of(trecho("manual", 0, 0.6));
        var pesquisa = pesquisa(limites(2, 12), achados, documento("manual", 3));
        var primeira = pesquisa.primeira();
        agora = agora.plusSeconds(31);

        assertThat(pesquisa.ampliada(primeira)).isEqualTo(achados);
        assertThat(pesquisa.cortada()).isTrue();
    }
}
