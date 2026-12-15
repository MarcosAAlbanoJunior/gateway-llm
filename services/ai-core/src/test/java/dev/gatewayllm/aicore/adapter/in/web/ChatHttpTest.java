package dev.gatewayllm.aicore.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.application.RespostaDoModelo;
import dev.gatewayllm.aicore.application.Uso;
import dev.gatewayllm.aicore.domain.Fonte;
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
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code POST /chat} de ponta a ponta dentro do ai-core: servidor real, JWT assinado no teste com
 * as mesmas regras de validação da produção e o modelo trocado por um dublê.
 */
@ServidorDeTeste
@AutoConfigureTracing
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
                return new RespostaDoModelo("chat", new Uso(12, 3));
            };
        }
    }

    /** Pergunta que a busca dublê responde com uma fonte; as outras não acham nada. */
    static final String PERGUNTA_COM_FONTE = "qual o limite do PIX noturno?";

    static final Fonte FONTE_PIX = new Fonte(
            "doc-123", "Política de limites PIX", 4, 0.87, "O limite diário no período noturno é de R$ 1.000,00.");

    @TestConfiguration
    static class BuscaDuble {

        @Bean
        @Primary
        BuscaDeTrechos buscaDuble() {
            return (perfil, pergunta, grupos, topK) -> pergunta.equals(PERGUNTA_COM_FONTE) ? List.of(FONTE_PIX) : List.of();
        }
    }

    @LocalServerPort
    int porta;

    @Autowired
    JwtDecoder decoder;

    HttpResponse<String> postarChat(String token) throws IOException, InterruptedException {
        return postarChat(token, "oi?");
    }

    HttpResponse<String> postarChat(String token, String pergunta) throws IOException, InterruptedException {
        String corpo = JsonMapper.shared().writeValueAsString(Map.of("question", pergunta));
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/chat"))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(corpo));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient().send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void deveResponderEmSseComOsDeltasEmOrdemEOEventoFinalNoFim() throws Exception {
        var resposta = postarChat(TOKENS.comPapeis("default-roles-gateway-llm", "analista"), PERGUNTA_COM_FONTE);

        assertThat(resposta.statusCode()).isEqualTo(200);
        assertThat(resposta.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("text/event-stream"));
        var eventos = EventosSse.ler(resposta.body());
        assertThat(eventos).extracting(EventosSse.Evento::nome).containsExactly("delta", "delta", "delta", "final");
        assertThat(eventos.subList(0, 3)).extracting(EventosSse.Evento::dados).containsExactly(
                "{\"text\":\"Olá\"}", "{\"text\":\", \"}", "{\"text\":\"mundo\"}");
        assertThat(PERFIS_CHAMADOS).contains(Perfil.ANALISTA);
    }

    /**
     * Testes de contrato do evento final (§5.3): nomes, tipos e presença de cada campo são os dos
     * arquivos em {@code contrato/}, os mesmos que o teste do tipo TypeScript em apps/web lê. Só o
     * {@code traceId} muda a cada requisição: confere o formato e compara o resto.
     */
    @Test
    void deveResponderNaoEncontreiSemChamarOModeloQuandoNaoHaTrecho() throws Exception {
        int chamadasAntes = PERFIS_CHAMADOS.size();

        var eventos = EventosSse.ler(postarChat(TOKENS.comPapeis("analista"), "oi?").body());

        assertThat(eventos).extracting(EventosSse.Evento::nome).containsExactly("delta", "final");
        assertThat(eventos.getFirst().dados()).contains("Não encontrei informação sobre isso nos documentos.");
        assertThat(PERFIS_CHAMADOS).hasSize(chamadasAntes);
    }

    @Test
    void deveTerminarComOEventoFinalSemModeloDoContratoQuandoNaoHaTrecho() throws Exception {
        conferirContrato("oi?", "/contrato/evento-final-sem-modelo.json");
    }

    @Test
    void deveTerminarComOEventoFinalComFontesDoContrato() throws Exception {
        conferirContrato(PERGUNTA_COM_FONTE, "/contrato/evento-final-com-fontes.json");
    }

    private void conferirContrato(String pergunta, String arquivoDoContrato) throws Exception {
        var resposta = postarChat(TOKENS.comPapeis("analista"), pergunta);
        var finais = EventosSse.ler(resposta.body()).stream().filter(e -> e.nome().equals("final")).toList();
        assertThat(finais).hasSize(1);

        JsonMapper json = JsonMapper.builder().build();
        ObjectNode recebido = (ObjectNode) json.readTree(finais.getFirst().dados());
        ObjectNode contrato;
        try (var arquivo = getClass().getResourceAsStream(arquivoDoContrato)) {
            contrato = (ObjectNode) json.readTree(arquivo);
        }

        assertThat(recebido.get("traceId").isString()).isTrue();
        assertThat(recebido.get("traceId").asString()).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
        recebido.remove("traceId");
        contrato.remove("traceId");
        assertThat(recebido).isEqualTo(contrato);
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
