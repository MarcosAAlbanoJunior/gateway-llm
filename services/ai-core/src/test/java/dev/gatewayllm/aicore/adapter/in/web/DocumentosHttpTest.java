package dev.gatewayllm.aicore.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.application.RepositorioDeTrechos;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /documents} dentro do ai-core: servidor real, JWT assinado no teste e o repositório de
 * trechos trocado por um dublê em memória (o banco fica para o teste do adapter).
 */
@ServidorDeTeste
@TestPropertySource(properties = "UPLOAD_MAX_BYTES=" + DocumentosHttpTest.LIMITE)
class DocumentosHttpTest {

    /** Limite de upload deste teste, pequeno para o 413 não exigir arquivo grande. */
    static final int LIMITE = 4096;

    static final TokensDeTeste TOKENS = new TokensDeTeste();
    static final List<TrechoDeDocumento> GRAVADOS = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class Dubles {

        @Bean
        @Primary
        JwtDecoder decoderDeTeste() {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(TOKENS.chavePublica()).build();
            decoder.setJwtValidator(ValidadorDeJwt.para(TokensDeTeste.EMISSOR, TokensDeTeste.AUDIENCIA));
            return decoder;
        }

        @Bean
        @Primary
        RepositorioDeTrechos repositorioEmMemoria() {
            return GRAVADOS::addAll;
        }
    }

    @LocalServerPort
    int porta;

    @BeforeEach
    void limpar() {
        GRAVADOS.clear();
    }

    record Parte(String nome, String nomeDoArquivo, String tipo, String conteudo) {}

    HttpResponse<String> enviar(String token, Parte... partes) throws IOException, InterruptedException {
        String fronteira = "----fronteira-de-teste";
        var corpo = new ByteArrayOutputStream();
        for (Parte p : partes) {
            corpo.writeBytes(("--" + fronteira + "\r\nContent-Disposition: form-data; name=\"" + p.nome() + "\""
                    + (p.nomeDoArquivo() == null ? "" : "; filename=\"" + p.nomeDoArquivo() + "\"")
                    + (p.tipo() == null ? "" : "\r\nContent-Type: " + p.tipo())
                    + "\r\n\r\n" + p.conteudo() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        corpo.writeBytes(("--" + fronteira + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/documents"))
                .header("Content-Type", "multipart/form-data; boundary=" + fronteira)
                .POST(HttpRequest.BodyPublishers.ofByteArray(corpo.toByteArray()));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        try (var http = HttpClient.newHttpClient()) {
            return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    static Parte arquivo(String nome, String tipo, String conteudo) {
        return new Parte("file", nome, tipo, conteudo);
    }

    static Parte campo(String nome, String valor) {
        return new Parte(nome, null, null, valor);
    }

    @Test
    void deveIngerirTextoDoGestorEmGestoresEDevolverOIdEOsTrechos() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("gestor"),
                arquivo("bonus.txt", "text/plain", "Meta de bônus 2027: 12%. Contato a@b.com"),
                campo("accessGroup", "gestores"),
                campo("title", "Bônus 2027"));

        assertThat(resposta.statusCode()).isEqualTo(200);
        var json = JsonMapper.shared().readTree(resposta.body());
        assertThat(json.get("chunks").asInt()).isEqualTo(1);
        assertThat(json.get("documentId").asString()).isNotBlank();
        assertThat(GRAVADOS).singleElement().satisfies(t -> {
            assertThat(t.idDoDocumento()).isEqualTo(json.get("documentId").asString());
            assertThat(t.titulo()).isEqualTo("Bônus 2027");
            assertThat(t.grupo()).isEqualTo(GrupoDeAcesso.GESTORES);
            assertThat(t.enviadoPor()).isEqualTo("sub-de-teste");
            assertThat(t.texto()).isEqualTo("Meta de bônus 2027: 12%. Contato [EMAIL_1]");
        });
    }

    @Test
    void deveUsarONomeDoArquivoComoTituloQuandoNaoVemTitulo() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("analista"),
                arquivo("pix.txt", "text/plain", "Limite do PIX noturno."), campo("accessGroup", "publico"));

        assertThat(resposta.statusCode()).isEqualTo(200);
        assertThat(GRAVADOS).singleElement().extracting(TrechoDeDocumento::titulo).isEqualTo("pix.txt");
    }

    @Test
    void deveRecusarCom403OAnalistaEnviandoParaGestoresSemGravarNada() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("analista"),
                arquivo("bonus.txt", "text/plain", "segredo"), campo("accessGroup", "gestores"));

        assertThat(resposta.statusCode()).isEqualTo(403);
        assertThat(resposta.body()).contains("grupo_fora_do_alcance");
        assertThat(GRAVADOS).isEmpty();
    }

    @Test
    void deveRecusarCom413ArquivoAcimaDoLimiteSemGravarNada() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("gestor"),
                arquivo("grande.txt", "text/plain", "a".repeat(LIMITE + 1)), campo("accessGroup", "gestores"));

        assertThat(resposta.statusCode()).isEqualTo(413);
        assertThat(resposta.body()).contains("arquivo_grande_demais");
        assertThat(GRAVADOS).isEmpty();
    }

    @Test
    void deveResponder413MesmoComOCorpoMuitoAcimaDoLimite() throws Exception {
        // Bem acima dos 2 MB que o Tomcat descarta por padrão antes de fechar a conexão.
        var resposta = enviar(TOKENS.comPapeis("gestor"),
                arquivo("enorme.txt", "text/plain", "a".repeat(3 * 1024 * 1024)), campo("accessGroup", "gestores"));

        assertThat(resposta.statusCode()).isEqualTo(413);
        assertThat(GRAVADOS).isEmpty();
    }

    @Test
    void deveRecusarCom400GrupoQueNaoExiste() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("gestor"),
                arquivo("a.txt", "text/plain", "texto"), campo("accessGroup", "diretoria"));

        assertThat(resposta.statusCode()).isEqualTo(400);
        assertThat(resposta.body()).contains("grupo_invalido");
        assertThat(GRAVADOS).isEmpty();
    }

    @Test
    void deveRecusarCom400SemGrupo() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("gestor"), arquivo("a.txt", "text/plain", "texto"));

        assertThat(resposta.statusCode()).isEqualTo(400);
        assertThat(resposta.body()).contains("grupo_invalido");
        assertThat(GRAVADOS).isEmpty();
    }

    @Test
    void deveRecusarCom415ArquivoDeTipoForaDaLista() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("gestor"),
                arquivo("dados.csv", "text/csv", "a,b\n1,2"), campo("accessGroup", "gestores"));

        assertThat(resposta.statusCode()).isEqualTo(415);
        assertThat(resposta.body()).contains("tipo_nao_suportado");
        assertThat(GRAVADOS).isEmpty();
    }

    @Test
    void deveRecusarCom422ArquivoSemTexto() throws Exception {
        var resposta = enviar(TOKENS.comPapeis("gestor"),
                arquivo("vazio.txt", "text/plain", "   "), campo("accessGroup", "gestores"));

        assertThat(resposta.statusCode()).isEqualTo(422);
        assertThat(resposta.body()).contains("documento_sem_texto");
        assertThat(GRAVADOS).isEmpty();
    }

    @Test
    void deveRecusarSemTokenCom401() throws Exception {
        var resposta = enviar(null, arquivo("a.txt", "text/plain", "x"), campo("accessGroup", "publico"));

        assertThat(resposta.statusCode()).isEqualTo(401);
    }
}
