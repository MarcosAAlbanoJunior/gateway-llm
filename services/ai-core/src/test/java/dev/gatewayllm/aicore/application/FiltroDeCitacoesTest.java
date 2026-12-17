package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.gatewayllm.aicore.domain.Fonte;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FiltroDeCitacoesTest {

    private static final Fonte CRECHE = new Fonte("doc-1", "Manual", 4, 0.8, "Auxílio-creche: R$ 650 por filho, até os cinco anos.");
    private static final Fonte SAUDE = new Fonte("doc-1", "Manual", 1, 0.7, "Plano de saúde: cobre o cônjuge e os filhos.");
    private static final Fonte VIAGEM = new Fonte("doc-2", "Viagens", 2, 0.6, "Diária de hotel: até R$ 480 nas capitais.");

    private final List<String> entregues = new ArrayList<>();

    private List<Fonte> citadas(String... trechos) {
        var filtro = new FiltroDeCitacoes(entregues::add, List.of(CRECHE, SAUDE, VIAGEM));
        List.of(trechos).forEach(filtro);
        return filtro.citadas();
    }

    private String texto() {
        return String.join("", entregues);
    }

    @Test
    void deveDevolverSoAsCitadasENumerarNaOrdemEmQueAparecem() {
        assertThat(citadas("Até R$ 480 [3]. São R$ 650 [1], e a diária não muda [3].")).containsExactly(VIAGEM, CRECHE);
        assertThat(texto()).isEqualTo("Até R$ 480 [1]. São R$ 650 [2], e a diária não muda [1].");
    }

    @Test
    void deveEntregarAosPoucosEJuntarACitacaoQueChegaPartida() {
        assertThat(citadas("Até", " R$ 480", " ", "[", "3", "]", ".")).containsExactly(VIAGEM);
        assertThat(entregues).containsExactly("Até", " R$ 480", " [1]", ".");
    }

    @ParameterizedTest
    @ValueSource(strings = {"São R$ 650 [9] [1].", "São R$ 650 [0][1].", "São R$ 650 [1, 9]."})
    void naoDeveMostrarCitacaoAUmaFonteQueNaoExiste(String resposta) {
        assertThat(citadas(resposta)).containsExactly(CRECHE);
        assertThat(texto()).isIn("São R$ 650 [1].", "São R$ 650[1].");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"Sim [2, 3].|Sim [1][2].", "Sim [2 e 3].|Sim [1][2].", "Sim [2][3].|Sim [1][2].",
        "Sim [2-3].|Sim [1][2].", "Sim [Fontes 2, e 3].|Sim [1][2].", "Sim [fonte 2] [trecho 3].|Sim [1] [2]."})
    void deveEntenderVariasFontesJuntas(String resposta, String esperada) {
        assertThat(citadas(resposta)).containsExactly(SAUDE, VIAGEM);
        assertThat(texto()).isEqualTo(esperada);
    }

    @ParameterizedTest
    @ValueSource(strings = {"O CPF é [CPF_1] [1].", "Uma lista [a, b] [1] ", "Sem fim [1] [",
        "Bônus [2027] [1].", "Formulário [105] [1]."})
    void naoDeveMexerNoQueNaoECitacao(String resposta) {
        citadas(resposta);

        assertThat(texto()).isEqualTo(resposta);
    }

    /** Medido: o trecho com mais palavras da resposta era o certo em 465 de 465; o de maior score, em 435. */
    @ParameterizedTest
    @ValueSource(strings = {"Cobre o cônjuge e os filhos.", "Cobre o cônjuge e os filhos [7]."})
    void semCitacaoValidaDeveMostrarOTrechoMaisParecidoComAResposta(String resposta) {
        assertThat(citadas(resposta)).containsExactly(SAUDE);
        assertThat(texto()).isEqualTo("Cobre o cônjuge e os filhos.");
    }

    @Test
    void deveDizerQuandoSoHaviaCitacaoInexistente() {
        var filtro = new FiltroDeCitacoes(entregues::add, List.of(CRECHE));
        filtro.accept("[5]");

        assertThat(filtro.citadas()).isEmpty();
        assertThat(entregues).isEmpty();
    }

    /** O modelo às vezes entra em repetição. */
    @Test
    void naoDeveTravarNemSegurarUmaRepeticaoSemFim() {
        String repeticao = "[1" + ",1".repeat(20_000) + " ".repeat(20_000);

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> citadas(repeticao));
        assertThat(texto()).isEqualTo(repeticao);

        entregues.clear();
        var aosPoucos = new FiltroDeCitacoes(entregues::add, List.of(CRECHE));
        repeticao.substring(0, 100).chars().forEach(c -> aosPoucos.accept(String.valueOf((char) c)));
        assertThat(texto()).as("antes do fim, já entregou quase tudo").hasSizeGreaterThan(50);
    }

    @Test
    void semCitacaoNemPalavraEmComumDeveMostrarOTrechoDeMaiorScore() {
        assertThat(citadas("Sim.")).containsExactly(CRECHE);
    }
}
