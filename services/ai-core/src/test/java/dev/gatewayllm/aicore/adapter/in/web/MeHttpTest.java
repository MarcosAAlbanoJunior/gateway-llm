package dev.gatewayllm.aicore.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import tools.jackson.databind.json.JsonMapper;

/** {@code GET /me}: perfil e grupos do solicitante, da regra do domínio (ADR-0010). */
@ServidorDeTeste
class MeHttpTest {

    static final TokensDeTeste TOKENS = new TokensDeTeste();

    @TestConfiguration
    static class Dubles {

        @Bean
        @Primary
        JwtDecoder decoderDeTeste() {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(TOKENS.chavePublica()).build();
            decoder.setJwtValidator(ValidadorDeJwt.para(TokensDeTeste.EMISSOR, TokensDeTeste.AUDIENCIA));
            return decoder;
        }
    }

    @LocalServerPort
    int porta;

    HttpResponse<String> me(String token) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/me")).GET();
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        try (var http = HttpClient.newHttpClient()) {
            return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void deveDevolverOPerfilEOsGruposDoAnalista() throws Exception {
        var resposta = me(TOKENS.comPapeis("default-roles-gateway-llm", "analista"));

        assertThat(resposta.statusCode()).isEqualTo(200);
        assertThat(JsonMapper.shared().readTree(resposta.body()))
                .isEqualTo(JsonMapper.shared().readTree("{\"profile\":\"analista\",\"groups\":[\"publico\",\"analistas\"]}"));
    }

    @Test
    void deveDevolverOsTresGruposDoGestor() throws Exception {
        var resposta = me(TOKENS.comPapeis("gestor"));

        assertThat(JsonMapper.shared().readTree(resposta.body()))
                .isEqualTo(JsonMapper.shared().readTree("{\"profile\":\"gestor\",\"groups\":[\"publico\",\"analistas\",\"gestores\"]}"));
    }

    @Test
    void deveRecusarSemTokenCom401() throws Exception {
        assertThat(me(null).statusCode()).isEqualTo(401);
    }

    @Test
    void deveRecusarPerfilAusenteOuDuploCom403() throws Exception {
        assertThat(me(TOKENS.comPapeis("default-roles-gateway-llm")).statusCode()).isEqualTo(403);
        assertThat(me(TOKENS.comPapeis("analista", "gestor")).statusCode()).isEqualTo(403);
    }
}
