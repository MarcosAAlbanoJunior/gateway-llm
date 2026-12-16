package dev.gatewayllm.aicore.adapter.out.texto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class DivisorPorEstruturaTest {

    static List<String> dividir(int tokens, String texto) {
        return new DivisorPorEstrutura(tokens).dividir(texto);
    }

    static String frases(String assunto, int quantas) {
        return IntStream.rangeClosed(1, quantas)
                .mapToObj(i -> "A regra " + i + " de " + assunto + " vale para todos.")
                .collect(Collectors.joining(" "));
    }

    @Test
    void deveDevolverUmPedacoSoParaTextoCurto() {
        assertThat(dividir(500, "Um documento curto.")).containsExactly("Um documento curto.");
    }

    @Test
    void deveFazerUmPedacoPorSecaoComOTituloDela() {
        assertThat(dividir(500, "## Férias\n\nTrinta dias por ano.\n\n## Creche\n\nAté os cinco anos."))
                .containsExactly("Férias\nTrinta dias por ano.", "Creche\nAté os cinco anos.");
    }

    @Test
    void deveJuntarOTituloDoDocumentoAPrimeiraSecao() {
        assertThat(dividir(500, "# Manual\n\n## Férias\n\nTrinta dias por ano."))
                .containsExactly("Manual\nFérias\nTrinta dias por ano.");
    }

    /** No PDF o título não vem marcado: é a primeira linha do bloco, curta e sem ponto final. */
    @Test
    void deveReconhecerOTituloPelaFormaQuandoNaoVemMarcado() {
        assertThat(dividir(500, "Férias\nTrinta dias por ano.\n\nVendem-se dez dias.\n\nCreche\n\nAté os cinco anos."))
                .containsExactly("Férias\nTrinta dias por ano.\n\nVendem-se dez dias.", "Creche\nAté os cinco anos.");
    }

    @Test
    void naoDeveTomarItemDeListaNemFraseCurtaPorTitulo() {
        assertThat(dividir(500, "Contatos\n• Atendimento: ramal 10\n• Suporte: ramal 20\n\nLigue antes.\nFechamos às 18h."))
                .containsExactly("Contatos\n• Atendimento: ramal 10\n• Suporte: ramal 20\n\nLigue antes.\nFechamos às 18h.");
    }

    @Test
    void deveCortarSecaoGrandeEntreParagrafosERepetirOTitulo() {
        String a = frases("férias", 5);
        String b = frases("folga", 5);

        assertThat(dividir(90, "## Descanso\n\n" + a + "\n\n" + b)).containsExactly("Descanso\n" + a, "Descanso\n" + b);
    }

    @Test
    void deveCortarParagrafoGrandeEntreFrases() {
        List<String> pedacos = dividir(60, "## Descanso\n\n" + frases("férias", 20));

        assertThat(pedacos).hasSizeGreaterThan(3).allSatisfy(p -> assertThat(p).startsWith("Descanso\nA regra").endsWith("para todos."));
    }

    @Test
    void nuncaDevePassarDoTetoDeTokensNemPerderPalavras() {
        String semPontuacao = IntStream.range(0, 400).mapToObj(i -> "palavra" + i).collect(Collectors.joining(" "));
        String texto = "# Manual\n\n## Regras\n\n" + frases("férias", 30) + "\n\n" + semPontuacao + "\n\n## Fim\n\nAcabou.";

        List<String> pedacos = dividir(80, texto);

        assertThat(pedacos).allSatisfy(p -> assertThat(DivisorPorEstrutura.tokens(p)).isLessThanOrEqualTo(80));
        assertThat(pedacos.stream().flatMap(p -> Arrays.stream(p.split("\\s+"))).toList())
                .containsAll(Arrays.stream(texto.split("\\s+")).filter(t -> !t.startsWith("#")).toList());
    }

    @Test
    void naoDevePerderTituloSemConteudo() {
        assertThat(dividir(500, "## Férias\n\nTrinta dias.\n\n## Anexos")).containsExactly("Férias\nTrinta dias.", "Anexos");
    }

    /** Título maior que o teto não pode travar a divisão nem sumir. */
    @Test
    void deveTratarTituloEnormeComoTexto() {
        List<String> pedacos = dividir(40, "## " + frases("férias", 10) + "\n\nTrinta dias.");

        assertThat(pedacos).allSatisfy(p -> assertThat(DivisorPorEstrutura.tokens(p)).isLessThanOrEqualTo(40));
        assertThat(String.join(" ", pedacos)).contains("regra 10", "Trinta dias.");
    }

    @Test
    void deveCortarTextoSemEspacosQuePassaDoTeto() {
        String colado = "x1y2z3".repeat(300);

        List<String> pedacos = dividir(50, "## Chave\n\n" + colado);

        assertThat(pedacos).allSatisfy(p -> assertThat(DivisorPorEstrutura.tokens(p)).isLessThanOrEqualTo(50));
        assertThat(pedacos.stream().map(p -> p.replace("Chave\n", "")).collect(Collectors.joining())).isEqualTo(colado);
    }

    /** O upload aceita megabytes; o custo não pode crescer com o quadrado do tamanho. */
    @Test
    @Timeout(20)
    void deveDividirUmTextoGrandeSemPontuacaoEmPoucosSegundos() {
        assertThat(dividir(500, "abacaxi caravela 12345 ".repeat(40_000))).hasSizeGreaterThan(100);
    }

    @Test
    void naoDeveDevolverPedacoParaTextoEmBranco() {
        assertThat(dividir(500, "   \n ")).isEmpty();
    }

    @Test
    void deveSepararSecoesMarcadasComOTextoNaLinhaDeBaixo() {
        assertThat(dividir(500, "# Férias\nTrinta dias por ano.\n\n# Creche\nAté os cinco anos."))
                .containsExactly("Férias\nTrinta dias por ano.", "Creche\nAté os cinco anos.");
    }

    @Test
    void deveLerQuebrasDeLinhaDoWindows() {
        assertThat(dividir(500, "Férias\r\nTrinta dias\r\npor ano.\r\n\r\nCreche\r\n\r\nAté os cinco anos."))
                .containsExactly("Férias\nTrinta dias\npor ano.", "Creche\nAté os cinco anos.");
    }

    /** Com títulos marcados não é preciso adivinhar: passos e tabelas ficam na seção deles. */
    @Test
    void naoDeveAdivinharTituloQuandoODocumentoTrazTitulosMarcados() {
        assertThat(dividir(500, "## Acesso à VPN\n\nSiga os passos:\n\n1. Abra o aplicativo\n\n2. Informe a matrícula"
                        + "\n\n## Planos\n\nBásico\tR$ 10\nCompleto\tR$ 20"))
                .containsExactly(
                        "Acesso à VPN\nSiga os passos:\n\n1. Abra o aplicativo\n\n2. Informe a matrícula",
                        "Planos\nBásico\tR$ 10\nCompleto\tR$ 20");
    }

    @Test
    void naoDeveTomarPassoNumeradoNemLinhaDeTabelaPorTitulo() {
        String texto = "Acesso à VPN\n\nSiga os passos:\n\n1. Abra o aplicativo\n2. Informe a matrícula\n\nBásico\tR$ 10\nCompleto\tR$ 20";

        assertThat(dividir(500, texto)).containsExactly(texto.replaceFirst("\n\n", "\n"));
    }

    @Test
    void deveAceitarTituloNumerado() {
        assertThat(dividir(500, "1. Férias\n\nTrinta dias por ano.\n\n2. Creche\n\nAté os cinco anos."))
                .containsExactly("1. Férias\nTrinta dias por ano.", "2. Creche\nAté os cinco anos.");
    }

    /** Em texto quebrado numa largura fixa, a primeira linha de um parágrafo é curta e sem ponto final. */
    @Test
    void naoDeveTomarAPrimeiraLinhaDeUmParagrafoQuebradoPorTitulo() {
        String texto = """
                Férias

                O colaborador tem direito a trinta dias por ano, que podem
                ser divididos em até três períodos.

                O pedido é feito no portal e aprovado pela Diretoria de
                Pessoas em até cinco dias úteis.""";

        assertThat(dividir(500, texto)).containsExactly(texto.replaceFirst("\n\n", "\n"));
    }

    @Test
    void naoDeveTomarNumeroDePaginaPorTitulo() {
        assertThat(dividir(500, "Férias\n\nTrinta dias por ano.\n\nPágina 1 de 3\n\nVendem-se dez dias.\n\n2\n\nO resto é folga."))
                .hasSize(1);
    }

    @Test
    void deveCortarTabelaGrandeEntreLinhas() {
        List<String> linhas = IntStream.rangeClosed(1, 40).mapToObj(i -> "Serviço " + i + "\tcategoria\tR$ " + i + ",90").toList();

        List<String> pedacos = dividir(80, "## Preços\n\n" + String.join("\n", linhas));

        assertThat(pedacos).hasSizeGreaterThan(3).allSatisfy(p -> assertThat(p).startsWith("Preços\nServiço"));
        assertThat(pedacos.stream().flatMap(p -> p.lines().skip(1)).toList()).isEqualTo(linhas);
    }

    @Test
    void deveCortarProsaQuebradaEmLinhasEntreFrases() {
        String prosa = frases("férias", 20).replace(" vale ", "\nvale ");

        assertThat(dividir(60, "## Descanso\n\n" + prosa))
                .hasSizeGreaterThan(3)
                .allSatisfy(p -> assertThat(p).startsWith("Descanso\nA regra").endsWith("para todos."));
    }
}
