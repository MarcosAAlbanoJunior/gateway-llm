package dev.gatewayllm.aicore.adapter.out.texto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.gatewayllm.aicore.application.DocumentoSemTextoException;
import dev.gatewayllm.aicore.application.TipoNaoSuportadoException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.parsers.SAXParserFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.xml.sax.InputSource;

class ExtratorTikaTest {

    final ExtratorTika extrator = new ExtratorTika();

    static InputStream recurso(String nome) {
        return ExtratorTikaTest.class.getResourceAsStream("/documentos/" + nome);
    }

    @Test
    void deveExtrairOTextoDeUmPdf() {
        assertThat(extrator.extrair(recurso("limites-pix.pdf"), "limites-pix.pdf"))
                .contains("Limite do PIX noturno: R$ 1.000 por dia.");
    }

    @Test
    void deveExtrairOTextoDeUmDocx() {
        assertThat(extrator.extrair(recurso("viagens.docx"), "viagens.docx"))
                .contains("Política de viagens: diária de hotel de até R$ 650.");
    }

    @Test
    void deveMarcarOsTitulosESepararOsParagrafosDeUmDocx() {
        assertThat(extrator.extrair(recurso("secoes.docx"), "secoes.docx")).startsWith("""
                # Manual de teste

                ## Prazos

                O prazo é de cinco dias.

                Pedidos urgentes saem no mesmo dia.

                ## Contatos
                """);
    }

    /** O PDF não diz o que é título; o divisor o reconhece pela forma. */
    @Test
    void deveSepararOsParagrafosDeUmPdf() {
        assertThat(extrator.extrair(recurso("secoes.pdf"), "secoes.pdf"))
                .containsPattern("Prazos\\s*\\nO prazo é de cinco dias\\.\\s*\\n\\s*\\nPedidos urgentes");
    }

    @Test
    void deveIgnorarOsMarcadoresDeNavegacaoDeUmPdf() {
        assertThat(extrator.extrair(recurso("secoes.pdf"), "secoes.pdf")).containsOnlyOnce("Prazos").containsOnlyOnce("Contatos");
    }

    @Test
    void deveManterListasETabelas() {
        for (String arquivo : List.of("secoes.docx", "secoes.pdf")) {
            assertThat(extrator.extrair(recurso(arquivo), arquivo))
                    .contains("Atendimento: ramal 10", "Suporte: ramal 20")
                    .containsPattern("Básico\\s+R\\$ 10");
        }
    }

    @Test
    void deveExtrairTextoPuroEmUtf8() {
        var texto = new ByteArrayInputStream("Meta de bônus: 12%.".getBytes(StandardCharsets.UTF_8));

        assertThat(extrator.extrair(texto, "bonus.txt")).contains("Meta de bônus: 12%.");
    }

    @Test
    void deveDetectarOTipoPeloConteudoENaoPeloNome() {
        assertThat(extrator.extrair(recurso("viagens.docx"), "arquivo-sem-extensao"))
                .contains("Política de viagens");
    }

    @Test
    void deveDevolverTextoEmBrancoParaPdfSemTexto() {
        assertThat(extrator.extrair(recurso("sem-texto.pdf"), "sem-texto.pdf")).isBlank();
    }

    @Test
    void deveTratarPdfCorrompidoComoDocumentoSemTexto() {
        byte[] corrompido = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 9 0 R".getBytes(StandardCharsets.US_ASCII);

        assertThatThrownBy(() -> extrator.extrair(new ByteArrayInputStream(corrompido), "extrato.pdf"))
                .isInstanceOf(DocumentoSemTextoException.class);
    }

    @Test
    void deveRecusarTipoForaDaLista() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0x0d, 'I', 'H', 'D', 'R'};

        assertThatThrownBy(() -> extrator.extrair(new ByteArrayInputStream(png), "foto.png"))
                .isInstanceOf(TipoNaoSuportadoException.class)
                .hasMessageContaining("image/png");
    }

    private String extrairTexto(String texto) {
        return extrator.extrair(new ByteArrayInputStream(texto.getBytes(StandardCharsets.UTF_8)), "texto.txt");
    }

    @Test
    void deveManterAsLinhasDeUmTextoDoWindows() {
        assertThat(extrairTexto("Férias\r\nTrinta dias\r\npor ano.\r\n\r\nCreche"))
                .isEqualTo("Férias\nTrinta dias\npor ano.\n\nCreche");
    }

    @Test
    @Timeout(10)
    void deveAguentarMuitosEspacosEMuitasLinhasEmBranco() {
        assertThat(extrairTexto("Início." + " ".repeat(500_000) + "Meio." + "\n".repeat(500_000) + "Fim."))
                .startsWith("Início.").endsWith("Meio.\n\nFim.");
    }

    /** Um DOCX pequeno pode render centenas de milhões de caracteres; o limite protege a memória. */
    @Test
    void deveRecusarTextoExtraidoAcimaDoLimite() {
        assertThatThrownBy(() -> extrairTexto("Regra de férias. ".repeat(TextoComEstrutura.MAIOR_TEXTO / 17 + 1)))
                .isInstanceOf(DocumentoSemTextoException.class);
    }

    @Test
    void deveManterOTituloNumaLinhaEIgnorarOVazio() throws Exception {
        var texto = new TextoComEstrutura();
        var leitor = SAXParserFactory.newNSInstance().newSAXParser();

        leitor.parse(new InputSource(new StringReader(
                "<html><body><h1> </h1><h2>Regras\nde férias</h2><p>Trinta dias.</p></body></html>")), texto);

        assertThat(texto).hasToString("## Regras de férias\n\nTrinta dias.");
    }
}
