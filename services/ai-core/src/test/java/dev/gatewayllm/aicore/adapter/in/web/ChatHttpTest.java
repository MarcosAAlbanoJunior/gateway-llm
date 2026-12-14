package dev.gatewayllm.aicore.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.domain.Perfil;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * {@code POST /chat} de ponta a ponta dentro do ai-core: servidor real, JWT assinado no teste com
 * as mesmas regras de validação da produção e o modelo trocado por um dublê.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"gateway.litellm.chave-analista=sk-teste", "gateway.litellm.chave-gestor=sk-teste"})
class ChatHttpTest {

    static final TokensDeTeste TOKENS = new TokensDeTeste();
    static final List<Perfil> PERFIS_CHAMADOS = new CopyOnWriteArrayList<>();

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
        ModeloDeChat modeloDuble() {
            return (perfil, instrucoes, pergunta, aoReceberTrecho) -> {
                PERFIS_CHAMADOS.add(perfil);
                List.of("Olá", ", ", "mundo").forEach(aoReceberTrecho);
            };
        }
    }

    @LocalServerPort
    int porta;

    @Autowired
    JwtDecoder decoder;

    HttpResponse<String> postarChat(String token) throws IOException, InterruptedException {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/chat"))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"oi?\"}"));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient().send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void deveResponderEmSseComOsDeltasEmOrdemEDoneNoFim() throws Exception {
        var resposta = postarChat(TOKENS.comPapeis("default-roles-gateway-llm", "analista"));

        assertThat(resposta.statusCode()).isEqualTo(200);
        assertThat(resposta.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("text/event-stream"));
        assertThat(EventosSse.ler(resposta.body())).containsExactly(
                new EventosSse.Evento("delta", "{\"text\":\"Olá\"}"),
                new EventosSse.Evento("delta", "{\"text\":\", \"}"),
                new EventosSse.Evento("delta", "{\"text\":\"mundo\"}"),
                new EventosSse.Evento("done", "{}"));
        assertThat(PERFIS_CHAMADOS).contains(Perfil.ANALISTA);
    }

    @Test
    void deveRecusarSemTokenCom401() throws Exception {
        assertThat(postarChat(null).statusCode()).isEqualTo(401);
    }

    @Test
    void deveRecusarTokenAssinadoPorOutraChaveCom401() throws Exception {
        assertThat(postarChat(new TokensDeTeste().comPapeis("analista")).statusCode()).isEqualTo(401);
    }

    @Test
    void deveRecusarTokenExpiradoCom401() throws Exception {
        // Além da tolerância de relógio padrão (60 s).
        Instant passado = Instant.now().minus(Duration.ofMinutes(10));
        String token = TOKENS.emitir(c -> c.issueTime(Date.from(passado)).expirationTime(Date.from(passado.plusSeconds(300))));

        assertThat(postarChat(token).statusCode()).isEqualTo(401);
    }

    @Test
    void deveRecusarTokenSemAiCoreNoAudCom401() throws Exception {
        String token = TOKENS.emitir(c -> c.audience(List.of("account")));

        assertThat(postarChat(token).statusCode()).isEqualTo(401);
    }

    @Test
    void deveRecusarTokenDeOutroEmissorCom401() throws Exception {
        String token = TOKENS.emitir(c -> c.issuer("http://outro.teste/realms/gateway-llm"));

        assertThat(postarChat(token).statusCode()).isEqualTo(401);
    }

    @Test
    void deveRecusarTokenSemPapelDePerfilCom403SemChamarOModelo() throws Exception {
        int antes = PERFIS_CHAMADOS.size();

        var resposta = postarChat(TOKENS.comPapeis("default-roles-gateway-llm"));

        assertThat(resposta.statusCode()).isEqualTo(403);
        assertThat(resposta.body()).contains("perfil_invalido");
        assertThat(PERFIS_CHAMADOS).hasSize(antes);
    }

    @Test
    void deveRecusarTokenComDoisPapeisDePerfilCom403() throws Exception {
        var resposta = postarChat(TOKENS.comPapeis("analista", "gestor"));

        assertThat(resposta.statusCode()).isEqualTo(403);
        assertThat(resposta.body()).contains("perfil_invalido");
    }

    @Test
    void deveRecusarTokenSemRealmAccessCom403() throws Exception {
        String token = TOKENS.emitir(c -> c.claim("realm_access", null));

        assertThat(postarChat(token).statusCode()).isEqualTo(403);
    }
}
