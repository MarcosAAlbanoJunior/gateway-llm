package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.GrupoForaDoAlcanceException;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class IngerirDocumentoTest {

    static final Instant AGORA = Instant.parse("2026-12-14T12:00:00Z");

    /** Divide por linha; registra o texto que recebeu. */
    static final class DivisorPorLinha implements DivisorDeTexto {
        String recebido;

        @Override
        public List<String> dividir(String texto) {
            recebido = texto;
            return Arrays.stream(texto.split("\n")).filter(l -> !l.isBlank()).toList();
        }
    }

    static final class RepositorioEmMemoria implements RepositorioDeTrechos {
        final List<TrechoDeDocumento> gravados = new ArrayList<>();

        @Override
        public void gravar(List<TrechoDeDocumento> trechos) {
            gravados.addAll(trechos);
        }
    }

    /** Extrai lendo os bytes como UTF-8; registra os nomes de arquivo que recebeu. */
    static final class ExtratorUtf8 implements ExtratorDeTexto {
        final List<String> arquivos = new ArrayList<>();

        @Override
        public String extrair(InputStream conteudo, String nomeDoArquivo) {
            arquivos.add(nomeDoArquivo);
            try {
                return new String(conteudo.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    static NovoDocumento doc(String titulo, GrupoDeAcesso grupo, String texto) {
        return new NovoDocumento(titulo, grupo, "arquivo.txt", new ByteArrayInputStream(texto.getBytes(StandardCharsets.UTF_8)));
    }

    final ExtratorUtf8 extrator = new ExtratorUtf8();
    final DivisorPorLinha divisor = new DivisorPorLinha();
    final RepositorioEmMemoria repositorio = new RepositorioEmMemoria();
    final IngerirDocumento ingerir =
            new IngerirDocumento(extrator, divisor, repositorio, Clock.fixed(AGORA, ZoneOffset.UTC), () -> "doc-1");

    @Test
    void deveGravarUmTrechoPorPedacoComOsMetadadosDoDocumentoEOSubDoAutor() {
        var gestor = new Solicitante("sub-gestor", Perfil.GESTOR);

        var resultado = ingerir.executar(gestor, doc("Bônus 2027", GrupoDeAcesso.GESTORES, "linha um\nlinha dois"));

        assertThat(resultado).isEqualTo(new DocumentoIngerido("doc-1", 2));
        assertThat(repositorio.gravados).containsExactly(
                new TrechoDeDocumento("doc-1", "Bônus 2027", 0, GrupoDeAcesso.GESTORES, "sub-gestor", AGORA, "linha um"),
                new TrechoDeDocumento("doc-1", "Bônus 2027", 1, GrupoDeAcesso.GESTORES, "sub-gestor", AGORA, "linha dois"));
    }

    @Test
    void deveMascararOTextoInteiroAntesDeDividir() {
        var gestor = new Solicitante("s", Perfil.GESTOR);

        ingerir.executar(gestor, doc("t", GrupoDeAcesso.PUBLICO, "CPF 123.456.789-09\nde novo 123.456.789-09"));

        assertThat(divisor.recebido).isEqualTo("CPF [CPF_1]\nde novo [CPF_1]");
        assertThat(repositorio.gravados).extracting(TrechoDeDocumento::texto)
                .containsExactly("CPF [CPF_1]", "de novo [CPF_1]");
    }

    @Test
    void deveMascararTambemOTitulo() {
        var gestor = new Solicitante("s", Perfil.GESTOR);

        ingerir.executar(gestor, doc("contrato joao@empresa.com 123.456.789-09.txt", GrupoDeAcesso.PUBLICO, "texto"));

        assertThat(repositorio.gravados).singleElement()
                .extracting(TrechoDeDocumento::titulo).isEqualTo("contrato [EMAIL_1] [CPF_1].txt");
    }

    @Test
    void deveRecusarGrupoForaDoAlcanceDoPerfilSemGravarNada() {
        var analista = new Solicitante("sub-analista", Perfil.ANALISTA);

        assertThatThrownBy(() -> ingerir.executar(analista, doc("t", GrupoDeAcesso.GESTORES, "texto")))
                .isInstanceOf(GrupoForaDoAlcanceException.class);
        assertThat(extrator.arquivos).as("recusa antes de extrair").isEmpty();
        assertThat(divisor.recebido).isNull();
        assertThat(repositorio.gravados).isEmpty();
    }

    @Test
    void deveExtrairOTextoPeloExtratorComONomeDoArquivo() {
        ingerir.executar(new Solicitante("s", Perfil.GESTOR), doc("t", GrupoDeAcesso.PUBLICO, "texto"));

        assertThat(extrator.arquivos).containsExactly("arquivo.txt");
    }

    @Test
    void deveRecusarDocumentoSemTextoSemGravarNada() {
        var gestor = new Solicitante("s", Perfil.GESTOR);

        assertThatThrownBy(() -> ingerir.executar(gestor, doc("t", GrupoDeAcesso.PUBLICO, " \n\t ")))
                .isInstanceOf(DocumentoSemTextoException.class);
        assertThat(divisor.recebido).isNull();
        assertThat(repositorio.gravados).isEmpty();
    }

    @Test
    void deveAceitarOsGruposQueOPerfilEnxerga() {
        var analista = new Solicitante("sub-analista", Perfil.ANALISTA);

        ingerir.executar(analista, doc("t", GrupoDeAcesso.ANALISTAS, "texto"));

        assertThat(repositorio.gravados).singleElement()
                .extracting(TrechoDeDocumento::grupo).isEqualTo(GrupoDeAcesso.ANALISTAS);
    }
}
