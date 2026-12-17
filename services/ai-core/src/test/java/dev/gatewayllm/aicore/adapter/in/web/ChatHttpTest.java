package dev.gatewayllm.aicore.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.application.AlcanceDaPergunta;
import dev.gatewayllm.aicore.application.AssuntoDaPergunta;
import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.application.ClassificadorDePergunta;
import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.application.RespostaDoModelo;
import dev.gatewayllm.aicore.application.TipoDaPergunta;
import dev.gatewayllm.aicore.application.Troca;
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
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
@ExtendWith(OutputCaptureExtension.class)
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
                if (pergunta.equals("Pergunta: oi?")) {
                    aoReceberTrecho.accept("São trinta dias.");
                    return new RespostaDoModelo("chat", new Uso(12, 3));
                }
                List.of("Olá", ", ", "mundo").forEach(aoReceberTrecho);
                return new RespostaDoModelo("chat", new Uso(12, 3));
            };
        }
    }

    /** Pergunta que a busca dublê responde com uma fonte; as outras não acham nada. */
    static final String PERGUNTA_COM_FONTE = "qual o limite do PIX noturno?";

    static final String PERGUNTA_GERAL = "o que é juro composto?";

    static final String ASSUNTO = "limite do PIX noturno";
    static final List<List<Troca>> CONVERSAS_RECEBIDAS = new CopyOnWriteArrayList<>();

    static final Fonte FONTE_PIX = new Fonte(
            "doc-123", "Política de limites PIX", 4, 0.87, "O limite diário no período noturno é de R$ 1.000,00.");

    @TestConfiguration
    static class BuscaDuble {

        @Bean
        @Primary
        BuscaDeTrechos buscaDuble() {
            return (perfil, pergunta, grupos, documento, limite) ->
                    pergunta.equals(PERGUNTA_COM_FONTE) || pergunta.startsWith(ASSUNTO + ": ") ? List.of(FONTE_PIX) : List.of();
        }

        @Bean
        @Primary
        ClassificadorDePergunta classificadorDuble() {
            return (perfil, pergunta) -> pergunta.equals(PERGUNTA_GERAL) ? TipoDaPergunta.GERAL : TipoDaPergunta.EMPRESA;
        }

        @Bean
        @Primary
        AlcanceDaPergunta alcanceDuble() {
            return (perfil, pergunta) -> false;
        }

        @Bean
        @Primary
        AssuntoDaPergunta assuntoDuble() {
            return (perfil, anteriores, pergunta) -> {
                CONVERSAS_RECEBIDAS.add(anteriores);
                return Optional.of(ASSUNTO);
            };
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
        return postarChat(token, Map.of("question", pergunta));
    }

    HttpResponse<String> postarChat(String token, Map<String, ?> pedido) throws IOException, InterruptedException {
        String corpo = JsonMapper.shared().writeValueAsString(pedido);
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
                "{\"text\":\"Olá\"}", "{\"text\":\",\"}", "{\"text\":\" mundo\"}");
        assertThat(PERFIS_CHAMADOS).contains(Perfil.ANALISTA);
    }

    /**
     * Testes de contrato do evento final (§5.3): nomes, tipos e presença de cada campo são os dos
     * arquivos em {@code contrato/}, os mesmos que o teste do tipo TypeScript em apps/web lê. Só o
     * {@code traceId} muda a cada requisição: confere o formato e compara o resto.
     */
    @Test
    void deveTrocarPeloTextoFixoAExplicacaoQueTrazUmPrazo() throws Exception {
        var eventos = EventosSse.ler(postarChat(TOKENS.comPapeis("analista"), "oi?").body());

        assertThat(eventos).extracting(EventosSse.Evento::nome).containsExactly("delta", "final");
        assertThat(eventos.getFirst().dados()).contains("Não encontrei isso nos documentos. O RH pode confirmar").doesNotContain("trinta");
    }

    @Test
    void deveTerminarComOEventoFinalSemModeloDoContratoQuandoNaoHaTrecho() throws Exception {
        conferirContrato("oi?", "/contrato/evento-final-sem-modelo.json");
    }

    @Test
    void deveTerminarComOEventoFinalDaPerguntaGeralDoContrato() throws Exception {
        conferirContrato(PERGUNTA_GERAL, "/contrato/evento-final-geral.json");
    }

    @Test
    void deveTerminarComOEventoFinalComFontesDoContrato() throws Exception {
        conferirContrato(PERGUNTA_COM_FONTE, "/contrato/evento-final-com-fontes.json");
    }

    @Test
    void deveReceberAConversaETerminarComOAssuntoNoEventoFinalDoContrato() throws Exception {
        conferirContrato(
                Map.of("question", "e qual é ele?", "history", List.of(troca("Tem limite de PIX?", "Sim [1]."))),
                "/contrato/evento-final-continuacao.json");

        assertThat(CONVERSAS_RECEBIDAS.getLast()).containsExactly(new Troca("Tem limite de PIX?", "Sim [1]."));
    }

    /** Sem origem, ou com uma que o ai-core não conhece, a troca vale como sobre a empresa (ADR-0023). */
    @Test
    void deveReceberAOrigemDeCadaTrocaDaConversa() throws Exception {
        postarChat(TOKENS.comPapeis("analista"), conversaCom(
                Map.of("question", "a", "answer", "b", "origin", "general"),
                Map.of("question", "c", "answer", "d", "origin", "conversation"),
                Map.of("question", "e", "answer", "f", "origin", "internet")));

        assertThat(CONVERSAS_RECEBIDAS.getLast())
                .containsExactly(new Troca("a", "b", false), new Troca("c", "d", false), new Troca("e", "f", true));
    }

    static Map<String, String> troca(String pergunta, String resposta) {
        return Map.of("question", pergunta, "answer", resposta);
    }

    @Test
    void deveAceitarAConversaNoLimiteERecusarCom400OQuePassaDele() throws Exception {
        String token = TOKENS.comPapeis("analista");
        var noLimite = troca("p".repeat(500), "r".repeat(2000));

        assertThat(postarChat(token, conversaCom(noLimite, noLimite, noLimite)).statusCode()).isEqualTo(200);
        int antes = CONVERSAS_RECEBIDAS.size();
        assertThat(postarChat(token, conversaCom(noLimite, noLimite, noLimite, noLimite)).statusCode()).isEqualTo(400);
        assertThat(postarChat(token, conversaCom(troca("p".repeat(501), "r"))).statusCode()).isEqualTo(400);
        assertThat(postarChat(token, conversaCom(troca("p", "r".repeat(2001)))).statusCode()).isEqualTo(400);
        assertThat(postarChat(token, conversaCom(Map.of("question", "sem resposta"))).statusCode()).isEqualTo(400);
        assertThat(postarChat(token, Map.of("question", "oi?", "history", Collections.singletonList(null))).statusCode())
                .isEqualTo(400);
        assertThat(CONVERSAS_RECEBIDAS).hasSize(antes);
    }

    /** O log padrão do Spring para um pedido inválido repete o valor recusado, ainda sem mascaramento. */
    @Test
    void oPedidoRecusadoNaoDeveIrParaOLog(CapturedOutput log) throws Exception {
        String longo = "segredo-da-conversa".repeat(30);

        var resposta = postarChat(TOKENS.comPapeis("analista"), conversaCom(troca(longo, "r")));

        assertThat(resposta.statusCode()).isEqualTo(400);
        assertThat(resposta.body()).isEqualTo("{\"error\":\"pedido_invalido\"}");
        assertThat(log.getAll()).doesNotContain("segredo-da-conversa");
    }

    @SafeVarargs
    static Map<String, ?> conversaCom(Map<String, String>... trocas) {
        return Map.of("question", "e qual é ele?", "history", List.of(trocas));
    }

    private void conferirContrato(String pergunta, String arquivoDoContrato) throws Exception {
        conferirContrato(Map.of("question", pergunta), arquivoDoContrato);
    }

    private void conferirContrato(Map<String, ?> pedido, String arquivoDoContrato) throws Exception {
        var resposta = postarChat(TOKENS.comPapeis("analista"), pedido);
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
