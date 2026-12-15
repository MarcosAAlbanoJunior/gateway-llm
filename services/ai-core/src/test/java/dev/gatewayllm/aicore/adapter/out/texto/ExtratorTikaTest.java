package dev.gatewayllm.aicore.adapter.out.texto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.gatewayllm.aicore.application.DocumentoSemTextoException;
import dev.gatewayllm.aicore.application.TipoNaoSuportadoException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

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
}
