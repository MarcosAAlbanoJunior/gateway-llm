package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.gatewayllm.aicore.domain.Fonte;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FiltroDeCitacoesTest {

    private static final Fonte CRECHE = new Fonte("doc-1", "Manual", 4, 0.8, "Auxílio-creche: R$ 650 por filho, até os cinco anos.");
    private static final Fonte SAUDE = new Fonte("doc-1", "Manual", 1, 0.7, "Plano de saúde: cobre o cônjuge e os filhos.");
    private static final Fonte VIAGEM = new Fonte("doc-2", "Viagens", 2, 0.6, "Diária de hotel: até R$ 480 nas capitais.");

    private final List<String> entregues = new ArrayList<>();

    private boolean ampla;

    private List<Fonte> citadas(String... trechos) {
        var filtro = new FiltroDeCitacoes(entregues::add, List.of(CRECHE, SAUDE, VIAGEM), ampla);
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
        assertThat(entregues).containsExactly("Até", " R$ 480", " [1].");
    }

    @ParameterizedTest
    @ValueSource(strings = {"São R$ 650 [9] [1].", "São R$ 650 [0][1].", "São R$ 650 [1, 9]."})
    void naoDeveMostrarCitacaoAUmaFonteQueNaoExiste(String resposta) {
        assertThat(citadas(resposta)).containsExactly(CRECHE);
        assertThat(texto()).isIn("São R$ 650 [1].", "São R$ 650[1].");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"Sim [2, 3].|Sim [1][2].", "Sim [2 e 3].|Sim [1][2].", "Sim [2][3].|Sim [1][2].",
        "Sim [2-3].|Sim [1][2].", "Sim [Fontes 2, e 3].|Sim [1][2].", "Sim [fonte 2] [3].|Sim [1] [2].", "Sim [2] a [3].|Sim [1][2].", "Sim [2]–[3].|Sim [1][2]."})
    void deveEntenderVariasFontesJuntas(String resposta, String esperada) {
        assertThat(citadas(resposta)).containsExactly(SAUDE, VIAGEM);
        assertThat(texto()).isEqualTo(esperada);
    }

    @ParameterizedTest
    @ValueSource(strings = {"O CPF é [CPF_1] [1].", "Uma lista [a, b] [1] ", "Sem fim [1] [",
        "Bônus [2027] [1].", "Formulário [105] [1].", "Pago [1] a cada mês.", "Está no [trecho 3] [1]."})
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
    void semCitacaoUmaListaDeveMostrarAFonteDeCadaItem() {
        assertThat(citadas("Há ajudas:\n- Diária de hotel: até R$ 480\n- Auxílio-creche: R$ 650 por filho"))
                .containsExactly(VIAGEM, CRECHE);
    }

    /** O modelo costuma citar um trecho só no fim de uma lista tirada de vários. */
    @Test
    void naPerguntaAmplaCadaItemSemCitacaoDeveGanharAFonteDele() {
        ampla = true;

        assertThat(citadas("A empresa oferece ajuda com:\n- Plano de saúde\n- Auxílio-creche\n- Diária de hotel [3]"))
                .containsExactly(VIAGEM, SAUDE, CRECHE);
        assertThat(texto()).endsWith("- Diária de hotel [1]");
    }

    @Test
    void naPerguntaAmplaACitacaoDepoisDoPontoEDaFraseAnterior() {
        ampla = true;

        assertThat(citadas("O auxílio-creche cobre filhos até os cinco anos. [2] Para mais detalhes, fale com a empresa sobre filhos."))
                .containsExactly(SAUDE);
    }

    @Test
    void deveEntenderUmaCitacaoComDozeFontes() {
        var doze = IntStream.range(0, 12).mapToObj(i -> new Fonte("doc-1", "Manual", i, 0.5, "t" + i)).toList();
        var filtro = new FiltroDeCitacoes(entregues::add, doze, true);
        "Tudo [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12].".chars().forEach(c -> filtro.accept(String.valueOf((char) c)));

        assertThat(filtro.citadas()).isEqualTo(doze);
    }

    @Test
    void oItemDeUmaPalavraDeveIrParaOTrechoComElaNoTitulo() {
        var vale = new Fonte("doc-1", "Manual", 2, 0.9, "Vale-refeição\nNas férias o crédito é mantido.");
        var ferias = new Fonte("doc-1", "Manual", 5, 0.5, "Férias\nPodem ser divididas em três períodos.");
        var filtro = new FiltroDeCitacoes(entregues::add, List.of(vale, ferias), true);
        filtro.accept("- Férias");

        assertThat(filtro.citadas()).containsExactly(ferias);
    }

    @Test
    void deveDizerQuandoSoHaviaCitacaoInexistente() {
        var filtro = new FiltroDeCitacoes(entregues::add, List.of(CRECHE), false);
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
        var aosPoucos = new FiltroDeCitacoes(entregues::add, List.of(CRECHE), false);
        repeticao.substring(0, 300).chars().forEach(c -> aosPoucos.accept(String.valueOf((char) c)));
        assertThat(texto()).as("antes do fim, já entregou quase tudo").hasSizeGreaterThan(150);
    }

    @Test
    void semCitacaoNemPalavraEmComumDeveMostrarOTrechoDeMaiorScore() {
        assertThat(citadas("Sim.")).containsExactly(CRECHE);
    }
}
