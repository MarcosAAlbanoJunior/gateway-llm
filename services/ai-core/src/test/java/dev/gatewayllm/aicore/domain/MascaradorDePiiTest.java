package dev.gatewayllm.aicore.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MascaradorDePiiTest {

    private static String mascarar(String texto) {
        return MascaradorDePii.mascarar(texto);
    }

    @Test
    void deveTrocarCpfPontuadoPorMarcador() {
        assertThat(mascarar("Meu CPF é 123.456.789-09.")).isEqualTo("Meu CPF é [CPF_1].");
    }

    @Test
    void deveTrocarCpfSemPontuacaoQuandoODigitoVerificadorConfere() {
        assertThat(mascarar("cpf 12345678909 ok")).isEqualTo("cpf [CPF_1] ok");
    }

    @Test
    void deveTrocarEmailPorMarcador() {
        assertThat(mascarar("Fale com fulano.silva+rh@exemplo.com.br hoje"))
                .isEqualTo("Fale com [EMAIL_1] hoje");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "(11) 98765-4321",
        "11 98765-4321",
        "+55 11 98765-4321",
        "+55 (11) 3456-7890",
        "98765-4321",
        "+5511987654321",
        "11987654321",
        "+55 11 987654321",
        "11 987654321",
        "(11) 987654321",
        "+55 (11) 98765 4321",
        "11 98765 4321",
        "+55 11 3456 7890"
    })
    void deveTrocarTelefoneComESemDddEComESemMais55(String telefone) {
        assertThat(mascarar("ligue " + telefone + " amanhã")).isEqualTo("ligue [TELEFONE_1] amanhã");
    }

    @Test
    void deveDarOMesmoMarcadorAoMesmoValorMesmoComFormatosDiferentes() {
        assertThat(mascarar("123.456.789-09 e de novo 12345678909; FULANO@exemplo.com e fulano@exemplo.com"))
                .isEqualTo("[CPF_1] e de novo [CPF_1]; [EMAIL_1] e [EMAIL_1]");
    }

    @Test
    void deveNumerarValoresDiferentesEmOrdemDeAparicaoPorTipo() {
        assertThat(mascarar("a@x.com, 123.456.789-09, b@x.com, 987.654.321-00, 98765-4321"))
                .isEqualTo("[EMAIL_1], [CPF_1], [EMAIL_2], [CPF_2], [TELEFONE_1]");
    }

    @Test
    void deveRecomecarANumeracaoACadaTexto() {
        assertThat(mascarar("a@x.com b@x.com")).isEqualTo("[EMAIL_1] [EMAIL_2]");
        assertThat(mascarar("b@x.com")).isEqualTo("[EMAIL_1]");
    }

    @Test
    void deveDevolverOTextoIgualQuandoNaoHaPii() {
        String texto = "O limite diário do PIX noturno é de R$ 1.000,00 entre 20h e 6h.";
        assertThat(mascarar(texto)).isEqualTo(texto);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "pedido12345678909",
        "lote 12345678909x",
        "em 14/12/2026",
        "de 2025-2026",
        "de 2025 2026",
        "entre 2019 e 2026",
        "R$ 1.234.567,89",
        "CEP 01310-100",
        "protocolo 12345678901"
    })
    void naoDeveTrocarNumerosQueNaoSaoPii(String texto) {
        assertThat(mascarar(texto)).isEqualTo(texto);
    }

    @Test
    void naoDeveMexerEmMarcadoresJaPresentes() {
        assertThat(mascarar("[CPF_1] e [TELEFONE_2]")).isEqualTo("[CPF_1] e [TELEFONE_2]");
    }
}
