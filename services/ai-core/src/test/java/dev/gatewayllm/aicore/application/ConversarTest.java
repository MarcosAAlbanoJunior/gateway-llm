package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ConversarTest {

    /** Modelo fake: devolve os trechos configurados e registra o que recebeu. */
    static final class ModeloFake implements ModeloDeChat {
        final List<String> trechos;
        Perfil perfilRecebido;
        String instrucoesRecebidas;
        String perguntaRecebida;

        /** Resposta à segunda chamada; sem ela, o modelo repete a primeira. */
        String segundaResposta;
        int chamadas;

        ModeloFake(String... trechos) {
            this.trechos = List.of(trechos);
        }

        ModeloFake depois(String resposta) {
            segundaResposta = resposta;
            return this;
        }

        @Override
        public RespostaDoModelo responder(Perfil perfil, String instrucoes, String pergunta, Consumer<String> aoReceberTrecho) {
            perfilRecebido = perfil;
            instrucoesRecebidas = instrucoes;
            perguntaRecebida = pergunta;
            if (++chamadas == 2 && segundaResposta != null) {
                aoReceberTrecho.accept(segundaResposta);
            } else {
                trechos.forEach(aoReceberTrecho);
            }
            return new RespostaDoModelo("modelo-x", new Uso(12, 3));
        }
    }

    /** Busca fake: devolve as fontes configuradas e registra os parâmetros. */
    static final class BuscaFake implements BuscaDeTrechos {
        final List<Fonte> fontes;
        Perfil perfilRecebido;
        String perguntaRecebida;
        Set<GrupoDeAcesso> gruposRecebidos;
        int topKRecebido;
        /** O que a busca dentro de um documento devolve; sem isto, só os achados dele. */
        List<Fonte> documentoInteiro;

        BuscaFake(Fonte... fontes) {
            this.fontes = List.of(fontes);
        }

        @Override
        public List<Fonte> buscar(Perfil perfil, String pergunta, Set<GrupoDeAcesso> grupos, Optional<String> documento, int limite) {
            if (documento.isPresent()) {
                return documentoInteiro != null ? documentoInteiro
                        : fontes.stream().filter(f -> f.idDoDocumento().equals(documento.get())).toList();
            }
            perfilRecebido = perfil;
            perguntaRecebida = pergunta;
            gruposRecebidos = grupos;
            topKRecebido = limite;
            return fontes;
        }
    }

    static final double SCORE_MINIMO = 0.6;
    static final ParametrosDoRag PARAMETROS =
            new ParametrosDoRag(4, SCORE_MINIMO, "rag-v1", "Responda só com base no contexto.", "Converse.", "Use o sinal.", "Explique.",
                    new LimitesDaPesquisa(2, 12, Duration.ofSeconds(30)));
    static final Fonte BONUS = new Fonte("doc-1", "Bônus 2027", 0, 0.91, "Meta de bônus da diretoria em 2027: 12%.");
    static final Fonte PIX = new Fonte("doc-2", "PIX", 3, 0.74, "Limite noturno do PIX: R$ 1.000.");

    /** Assunto fake: devolve o configurado e registra o que recebeu. */
    static final class AssuntoFake implements AssuntoDaPergunta {
        final String assunto;
        Perfil perfilRecebido;
        List<Troca> anterioresRecebidas;
        String perguntaRecebida;

        AssuntoFake(String assunto) {
            this.assunto = assunto;
        }

        @Override
        public Optional<String> queFalta(Perfil perfil, List<Troca> anteriores, String pergunta) {
            perfilRecebido = perfil;
            anterioresRecebidas = anteriores;
            perguntaRecebida = pergunta;
            return Optional.ofNullable(assunto);
        }
    }

    static final List<Troca> CONVERSA = List.of(new Troca("Qual a meta de bônus?", "É de 12% [1]."));

    static Conversar conversar(ModeloDeChat modelo, BuscaDeTrechos busca) {
        return conversar(modelo, busca, new AssuntoFake(null));
    }

    static Conversar conversar(ModeloDeChat modelo, BuscaDeTrechos busca, AssuntoDaPergunta assunto) {
        return conversar(modelo, busca, assunto, new ClassificadorFake(TipoDaPergunta.EMPRESA));
    }

    static Conversar conversar(
            ModeloDeChat modelo, BuscaDeTrechos busca, AssuntoDaPergunta assunto, ClassificadorDePergunta classificador) {
        return new Conversar(modelo, busca, assunto, classificador, (perfil, pergunta) -> false, PARAMETROS, InstantSource.system());
    }

    /** Classificador fake: devolve o tipo configurado e registra o que recebeu. */
    static final class ClassificadorFake implements ClassificadorDePergunta {
        final TipoDaPergunta tipo;
        String perguntaRecebida;

        ClassificadorFake(TipoDaPergunta tipo) {
            this.tipo = tipo;
        }

        @Override
        public TipoDaPergunta classificar(Perfil perfil, String pergunta) {
            perguntaRecebida = pergunta;
            return tipo;
        }
    }

    private static ResultadoDaConversa perguntar(
            ModeloDeChat modelo, BuscaDeTrechos busca, ClassificadorDePergunta classificador, String pergunta) {
        return conversar(modelo, busca, new AssuntoFake(null), classificador)
                .executar(new Solicitante("s", Perfil.ANALISTA), List.of(), pergunta, t -> {});
    }

    private static ResultadoDaConversa perguntar(ModeloFake modelo, TipoDaPergunta tipo, String pergunta, List<String> recebidos) {
        return conversar(modelo, new BuscaFake(BONUS), new AssuntoFake("bônus"), new ClassificadorFake(tipo))
                .executar(new Solicitante("s", Perfil.ANALISTA), CONVERSA, pergunta, recebidos::add);
    }

    @Test
    void deveDevolverComoFonteSoOTrechoCitadoEGuardarTodosOsRecuperados() {
        var fraca = new Fonte("doc-3", "Refeitório", 0, 0.2, "Horário do refeitório.");
        var recebidos = new ArrayList<String>();

        var resultado = conversar(new ModeloFake("É de R$ 1.000 ", "[2", "]."), new BuscaFake(BONUS, PIX, fraca))
                .executar(new Solicitante("s", Perfil.GESTOR), List.of(), "qual o limite?", recebidos::add);

        assertThat(String.join("", recebidos)).isEqualTo("É de R$ 1.000 [1].");
        assertThat(resultado.fontes()).containsExactly(PIX);
        assertThat(resultado.recuperados()).containsExactly(BONUS, PIX, fraca);
    }

    @Test
    void deveTratarComoSemRespostaOTextoSoComCitacaoInexistente() {
        var recebidos = new ArrayList<String>();

        var resultado = perguntar(new ModeloFake("[5]").depois("O RH confirma."), TipoDaPergunta.EMPRESA, "e academia?", recebidos);

        assertThat(recebidos).containsExactly("O RH confirma.");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.NAO_ENCONTRADA);
    }

    static final Fonte BONUS_2 = new Fonte("doc-1", "Bônus 2027", 1, 0.2, "O bônus é pago em março.");

    private static ResultadoDaConversa pesquisar(ModeloFake modelo, BuscaFake busca, AlcanceDaPergunta alcance, List<String> recebidos) {
        return new Conversar(modelo, busca, new AssuntoFake(null), new ClassificadorFake(TipoDaPergunta.EMPRESA), alcance,
                PARAMETROS, InstantSource.system())
                .executar(new Solicitante("s", Perfil.GESTOR), List.of(), "fala do bônus", recebidos::add);
    }

    @Test
    void naPerguntaAmplaDeveResponderComODocumentoInteiro() {
        var modelo = new ModeloFake("12% [1], em março [2].");
        var busca = new BuscaFake(BONUS);
        busca.documentoInteiro = List.of(BONUS, BONUS_2);

        var resultado = pesquisar(modelo, busca, (perfil, pergunta) -> true, new ArrayList<>());

        assertThat(modelo.chamadas).isEqualTo(1);
        assertThat(modelo.perguntaRecebida).contains("em março");
        assertThat(modelo.instrucoesRecebidas).isEqualTo("Use o sinal.");
        assertThat(resultado.fontes()).containsExactly(BONUS, BONUS_2);
        assertThat(resultado.recuperados()).containsExactly(BONUS, BONUS_2);
        assertThat(resultado.incompleta()).isFalse();
    }

    @Test
    void naPerguntaAmplaDeveDizerQuandoODocumentoNaoCoube() {
        var busca = new BuscaFake(BONUS);
        busca.documentoInteiro = IntStream.range(0, 13).mapToObj(i -> new Fonte("doc-1", "Bônus 2027", i, 0.5, "t" + i)).toList();

        assertThat(pesquisar(new ModeloFake("ok [1]"), busca, (perfil, pergunta) -> true, new ArrayList<>()).incompleta()).isTrue();
    }

    @Test
    void deveLerODocumentoInteiroAntesDeDizerQueNaoEncontrou() {
        var modelo = new ModeloFake("SEM_RESPOSTA").depois("Em março [2].");
        var busca = new BuscaFake(BONUS);
        busca.documentoInteiro = List.of(BONUS, BONUS_2);
        var recebidos = new ArrayList<String>();

        var resultado = pesquisar(modelo, busca, (perfil, pergunta) -> false, recebidos);

        assertThat(String.join("", recebidos)).isEqualTo("Em março [1].");
        assertThat(resultado.fontes()).containsExactly(BONUS_2);
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.DOCUMENTOS);
    }

    @Test
    void naPerguntaAmplaDeveTentarSoComOsTrechosAchadosAntesDeDesistir() {
        var modelo = new ModeloFake("SEM_RESPOSTA").depois("12% [1].");
        var busca = new BuscaFake(BONUS);
        busca.documentoInteiro = List.of(BONUS, BONUS_2);

        assertThat(pesquisar(modelo, busca, (perfil, pergunta) -> true, new ArrayList<>()).fontes()).containsExactly(BONUS);
        assertThat(modelo.perguntaRecebida).doesNotContain("em março");
    }

    @Test
    void deveDizerQueODocumentoFoiCortadoTambemQuandoNaoEncontra() {
        var busca = new BuscaFake(BONUS);
        busca.documentoInteiro = IntStream.range(0, 13).mapToObj(i -> new Fonte("doc-1", "Bônus 2027", i, 0.5, "t" + i)).toList();

        var resultado = pesquisar(new ModeloFake("SEM_RESPOSTA"), busca, (perfil, pergunta) -> true, new ArrayList<>());

        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.NAO_ENCONTRADA);
        assertThat(resultado.incompleta()).isTrue();
    }

    @Test
    void semSaberOAlcanceDeveResponderComOsTrechosAchados() {
        AlcanceDaPergunta falha = (perfil, pergunta) -> {
            throw new IllegalStateException("LiteLLM fora do ar");
        };

        assertThat(pesquisar(new ModeloFake("ok [1]"), new BuscaFake(BONUS), falha, new ArrayList<>()).fontes()).containsExactly(BONUS);
    }

    @Test
    void deveGuardarOsRecuperadosTambemQuandoElesNaoRespondem() {
        var resultado = perguntar(new ModeloFake("SEM_RESPOSTA"), new BuscaFake(BONUS), new ClassificadorFake(TipoDaPergunta.EMPRESA), "academia?");

        assertThat(resultado.fontes()).isEmpty();
        assertThat(resultado.recuperados()).containsExactly(BONUS);
    }

    @Test
    void deveExplicarEmTermosGeraisQuandoOModeloSinalizaQueOsTrechosNaoRespondem() {
        var modelo = new ModeloFake("SEM_", "RESPOSTA").depois("Costuma ser um benefício. O RH confirma.");
        var recebidos = new ArrayList<String>();

        var resultado = perguntar(modelo, TipoDaPergunta.EMPRESA, "e academia?", recebidos);

        assertThat(recebidos).containsExactly("Costuma ser um benefício. O RH confirma.");
        assertThat(modelo.instrucoesRecebidas).isEqualTo("Explique.");
        assertThat(modelo.perguntaRecebida).isEqualTo("Assunto da conversa: bônus\nPergunta: e academia?");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.NAO_ENCONTRADA);
        assertThat(resultado.fontes()).isEmpty();
        assertThat(resultado.respondidaSemModelo()).isFalse();
    }

    @Test
    void deveTrocarAExplicacaoComDadoInventadoPeloTextoFixo() {
        var modelo = new ModeloFake("SEM_RESPOSTA").depois("Costuma ser de trinta dias. O RH confirma.");
        var recebidos = new ArrayList<String>();

        var resultado = perguntar(modelo, TipoDaPergunta.EMPRESA, "e academia?", recebidos);

        assertThat(recebidos).containsExactly(Conversar.NAO_ENCONTREI);
        assertThat(resultado.respondidaSemModelo()).isTrue();
        assertThat(resultado.modelo()).isEmpty();
        assertThat(resultado.uso()).isEqualTo(new Uso(0, 0));
    }

    @Test
    void deveResponderComoGeralQuandoOsTrechosNaoServemEAPerguntaEGeral() {
        var modelo = new ModeloFake("SEM_RESPOSTA").depois("Canberra.");
        var recebidos = new ArrayList<String>();

        var resultado = perguntar(modelo, TipoDaPergunta.GERAL, "qual a capital da Austrália?", recebidos);

        assertThat(recebidos).containsExactly("Canberra.");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.GERAL);
    }

    @Test
    void deveEntregarAosPoucosOQueNaoForOSinal() {
        var modelo = new ModeloFake("S", "EM", " juros", ", é de 12% [1].");
        var recebidos = new ArrayList<String>();

        var resultado = perguntar(modelo, TipoDaPergunta.EMPRESA, "e a meta?", recebidos);

        assertThat(recebidos).containsExactly("SEM juros", ", é de 12% [1].");
        assertThat(modelo.instrucoesRecebidas).isEqualTo("Use o sinal.");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.DOCUMENTOS);
    }

    @Test
    void deveEntregarUmaRespostaCurtaQueParecaOComecoDoSinal() {
        var recebidos = new ArrayList<String>();

        perguntar(new ModeloFake("Sem"), TipoDaPergunta.EMPRESA, "e a meta?", recebidos);

        assertThat(recebidos).containsExactly("Sem");
    }

    /** Na negativa, o modelo usa o sinal mesmo quando o trecho responde: vale o "não sei" da resposta inteira. */
    @Test
    void perguntaNaNegativaDeveUsarAsInstrucoesSemOSinal() {
        var modelo = new ModeloFake("Tem, ", "de 12% [1].");
        var recebidos = new ArrayList<String>();

        var resultado = perguntar(modelo, TipoDaPergunta.EMPRESA, "nao tem bônus?", recebidos);

        assertThat(modelo.instrucoesRecebidas).isEqualTo("Responda só com base no contexto.");
        assertThat(recebidos).containsExactly("Tem, de 12% [1].");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.DOCUMENTOS);
    }

    @Test
    void oNaoNumaOracaoSecundariaNaoTornaAPerguntaNegativa() {
        var modelo = new ModeloFake("O valor é descontado. [1]");

        perguntar(modelo, TipoDaPergunta.EMPRESA, "o que acontece se eu não entregar o relatório?", new ArrayList<>());

        assertThat(modelo.instrucoesRecebidas).isEqualTo("Use o sinal.");
    }

    @Test
    void deveResponderComOTextoFixoQuandoAExplicacaoFalha() {
        ModeloDeChat falha = (perfil, instrucoes, pergunta, t) -> {
            throw new IllegalStateException("LiteLLM fora do ar");
        };
        var recebidos = new ArrayList<String>();

        var resultado = conversar(falha, new BuscaFake())
                .executar(new Solicitante("s", Perfil.ANALISTA), List.of(), "tem academia?", recebidos::add);

        assertThat(recebidos).containsExactly(Conversar.NAO_ENCONTREI);
        assertThat(resultado.respondidaSemModelo()).isTrue();
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.NAO_ENCONTRADA);
    }

    @Test
    void perguntaNaNegativaSemRespostaDeveSerExplicadaEmTermosGerais() {
        var modelo = new ModeloFake("Não sei; o contexto não trata disso.").depois("O RH confirma.");
        var recebidos = new ArrayList<String>();

        var resultado = perguntar(modelo, TipoDaPergunta.EMPRESA, "não tem academia?", recebidos);

        assertThat(recebidos).containsExactly("O RH confirma.");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.NAO_ENCONTRADA);
    }

    @Test
    void deveResponderAPerguntaGeralComOModeloESemFontes() {
        var modelo = new ModeloFake("É o juro sobre juro.");

        var resultado = perguntar(modelo, new BuscaFake(), new ClassificadorFake(TipoDaPergunta.GERAL), "o que é juro composto?");

        assertThat(modelo.instrucoesRecebidas).isEqualTo("Converse.");
        assertThat(modelo.perguntaRecebida).isEqualTo("Mensagem: o que é juro composto?");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.GERAL);
        assertThat(resultado.fontes()).isEmpty();
        assertThat(resultado.respondidaSemModelo()).isFalse();
        assertThat(resultado.uso()).isEqualTo(new Uso(12, 3));
    }

    @Test
    void deveDizerQueFoiSoConversa() {
        var resultado = perguntar(new ModeloFake("Olá!"), new BuscaFake(), new ClassificadorFake(TipoDaPergunta.CONVERSA), "oi");

        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.CONVERSA);
    }

    @Test
    void deveMandarAConversaMascaradaAoResponderAPerguntaGeral() {
        var modelo = new ModeloFake("ok");
        var conversa = List.of(new Troca("sou a@b.com, o que é PIX?", "Um pagamento:\n- na hora", false));
        var classificador = new ClassificadorFake(TipoDaPergunta.GERAL);

        conversar(modelo, new BuscaFake(), new AssuntoFake("PIX"), classificador)
                .executar(new Solicitante("s", Perfil.ANALISTA), conversa, "dê um exemplo", t -> {});

        assertThat(classificador.perguntaRecebida).isEqualTo("PIX: dê um exemplo");
        assertThat(modelo.perguntaRecebida).isEqualTo("""
                Conversa até aqui:
                Usuário: sou [EMAIL_1], o que é PIX?
                Assistente: Um pagamento:
                - na hora

                Mensagem: dê um exemplo""");
    }

    /** Traduzida ou resumida sem os documentos, uma regra da empresa sairia com o aviso de que não é da empresa. */
    @Test
    void naoDeveMandarAsRespostasSobreAEmpresaAoResponderAPerguntaGeral() {
        var modelo = new ModeloFake("ok");
        var conversa = List.of(
                new Troca("Existe auxílio-creche?", "Sim, de R$ 650 [1].", true), new Troca("oi", "Olá!", false));

        conversar(modelo, new BuscaFake(), new AssuntoFake(null), new ClassificadorFake(TipoDaPergunta.GERAL))
                .executar(new Solicitante("s", Perfil.ANALISTA), conversa, "traduza sua resposta", t -> {});

        assertThat(modelo.perguntaRecebida).contains("Usuário: oi\nAssistente: Olá!").doesNotContain("creche", "650");
    }

    /** Uma pergunta que parece geral ("quem é Fulana?") pode estar respondida num documento. */
    @Test
    void deveUsarOsDocumentosQuandoABuscaAchaMesmoQueAPerguntaPareceGeral() {
        var modelo = new ModeloFake("ok");

        var resultado = perguntar(modelo, new BuscaFake(BONUS), new ClassificadorFake(TipoDaPergunta.GERAL), "o que é bônus?");

        assertThat(modelo.instrucoesRecebidas).isEqualTo("Use o sinal.");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.DOCUMENTOS);
        assertThat(resultado.fontes()).containsExactly(BONUS);
    }

    @Test
    void deveTratarComoDaEmpresaQuandoAClassificacaoFalha() {
        var modelo = new ModeloFake("não deveria aparecer");
        ClassificadorDePergunta falha = (perfil, pergunta) -> {
            throw new IllegalStateException("LiteLLM fora do ar");
        };

        var resultado = perguntar(modelo, new BuscaFake(), falha, "tem seguro de vida?");

        assertThat(modelo.instrucoesRecebidas).isEqualTo("Explique.");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.NAO_ENCONTRADA);
    }

    @Test
    void deveBuscarComOAssuntoNaPerguntaEMandaLoAoModeloNumaLinhaPropria() {
        var modelo = new ModeloFake("ok");
        var busca = new BuscaFake(BONUS);

        var resultado = conversar(modelo, busca, new AssuntoFake("meta de bônus"))
                .executar(new Solicitante("s", Perfil.GESTOR), CONVERSA, "e em 2028?", t -> {});

        assertThat(busca.perguntaRecebida).isEqualTo("meta de bônus: e em 2028?");
        assertThat(modelo.perguntaRecebida).endsWith("\n\nAssunto da conversa: meta de bônus\nPergunta: e em 2028?");
        assertThat(resultado.assunto()).contains("meta de bônus");
    }

    @Test
    void naoDeveProcurarOAssuntoNaPrimeiraPergunta() {
        var busca = new BuscaFake(BONUS);
        var assunto = new AssuntoFake("não deveria aparecer");

        var resultado = conversar(new ModeloFake("ok"), busca, assunto)
                .executar(new Solicitante("s", Perfil.GESTOR), List.of(), "qual a meta?", t -> {});

        assertThat(assunto.perguntaRecebida).as("não pode haver chamada a mais ao modelo").isNull();
        assertThat(busca.perguntaRecebida).isEqualTo("qual a meta?");
        assertThat(resultado.assunto()).isEmpty();
    }

    @Test
    void deveSeguirComAPerguntaComoVeioQuandoAProcuraDoAssuntoFalha() {
        var busca = new BuscaFake(BONUS);
        AssuntoDaPergunta falha = (perfil, anteriores, pergunta) -> {
            throw new IllegalStateException("LiteLLM fora do ar");
        };

        var resultado = conversar(new ModeloFake("ok"), busca, falha)
                .executar(new Solicitante("s", Perfil.GESTOR), CONVERSA, "e em 2028?", t -> {});

        assertThat(busca.perguntaRecebida).isEqualTo("e em 2028?");
        assertThat(resultado.fontes()).containsExactly(BONUS);
        assertThat(resultado.assunto()).isEmpty();
    }

    private static final ModeloFalhouException FORA_DO_AR = new ModeloFalhouException("HTTP 500", true) {};
    private static final ModeloFalhouException DEMOROU = new ModeloFalhouException("tempo esgotado", false) {};

    /** As próximas chamadas só fariam o usuário esperar de novo (ADR-0027). */
    @Test
    void comOModeloForaDoArDevePararNaPrimeiraChamadaQueFalha() {
        var busca = new BuscaFake(BONUS);
        AssuntoDaPergunta semAssunto = (perfil, anteriores, pergunta) -> {
            throw FORA_DO_AR;
        };
        assertThatThrownBy(() -> conversar(new ModeloFake("ok"), busca, semAssunto)
                .executar(new Solicitante("s", Perfil.GESTOR), CONVERSA, "e em 2028?", t -> {})).isSameAs(FORA_DO_AR);
        assertThat(busca.perguntaRecebida).isNull();

        var modelo = new ModeloFake("ok [1]");
        AlcanceDaPergunta semAlcance = (perfil, pergunta) -> {
            throw FORA_DO_AR;
        };
        assertThatThrownBy(() -> pesquisar(modelo, new BuscaFake(BONUS), semAlcance, new ArrayList<>())).isSameAs(FORA_DO_AR);
        ClassificadorDePergunta semTipo = (perfil, pergunta) -> {
            throw FORA_DO_AR;
        };
        assertThatThrownBy(() -> perguntar(modelo, new BuscaFake(), semTipo, "quem foi Isaac Newton?")).isSameAs(FORA_DO_AR);
        assertThat(modelo.perguntaRecebida).isNull();
    }

    @Test
    void quandoAProcuraDoAssuntoDemoraDeveSeguirPorqueOModeloPodeEstarCarregando() {
        AssuntoDaPergunta lento = (perfil, anteriores, pergunta) -> {
            throw DEMOROU;
        };

        assertThat(conversar(new ModeloFake("ok"), new BuscaFake(BONUS), lento)
                .executar(new Solicitante("s", Perfil.GESTOR), CONVERSA, "e em 2028?", t -> {}).fontes()).containsExactly(BONUS);
    }

    @Test
    void deveMascararAConversaEAPerguntaAntesDeProcurarOAssunto() {
        var assunto = new AssuntoFake(null);
        var conversa = List.of(new Troca("de quem é o CPF 123.456.789-09?", "É de a@b.com [1]."));

        conversar(new ModeloFake("ok"), new BuscaFake(BONUS), assunto)
                .executar(new Solicitante("s", Perfil.ANALISTA), conversa, "e o 123.456.789-09?", t -> {});

        assertThat(assunto.perfilRecebido).isEqualTo(Perfil.ANALISTA);
        assertThat(assunto.anterioresRecebidas)
                .containsExactly(new Troca("de quem é o CPF [CPF_1]?", "É de [EMAIL_1] [1]."));
        assertThat(assunto.perguntaRecebida).isEqualTo("e o [CPF_1]?");
    }

    @Test
    void pessoasDiferentesNaConversaENaPerguntaNaoPodemReceberOMesmoMarcador() {
        var assunto = new AssuntoFake(null);
        var conversa = List.of(new Troca("qual o limite do CPF 111.444.777-35?", "R$ 10 para 529.982.247-25 [1]."));

        conversar(new ModeloFake("ok"), new BuscaFake(BONUS), assunto)
                .executar(new Solicitante("s", Perfil.ANALISTA), conversa, "e o do 529.982.247-25?", t -> {});

        assertThat(assunto.perguntaRecebida).isEqualTo("e o do [CPF_1]?");
        assertThat(assunto.anterioresRecebidas)
                .containsExactly(new Troca("qual o limite do CPF [CPF_2]?", "R$ 10 para [CPF_1] [1]."));
    }

    @Test
    void deveRepassarOsTrechosDoModeloEmOrdem() {
        var modelo = new ModeloFake("Olá", ", ", "mundo");
        var recebidos = new ArrayList<String>();

        conversar(modelo, new BuscaFake(BONUS)).executar(new Solicitante("sub-1", Perfil.ANALISTA), List.of(), "oi?", recebidos::add);

        assertThat(recebidos).containsExactly("Olá", ",", " mundo");
    }

    @Test
    void deveBuscarComOsGruposDoPerfilEOTopKConfigurado() {
        var busca = new BuscaFake();

        conversar(new ModeloFake(), busca).executar(new Solicitante("s", Perfil.ANALISTA), List.of(), "qual o limite?", t -> {});

        assertThat(busca.perfilRecebido).isEqualTo(Perfil.ANALISTA);
        assertThat(busca.gruposRecebidos).isEqualTo(Perfil.ANALISTA.gruposDeAcesso());
        assertThat(busca.topKRecebido).isEqualTo(4);
    }

    @Test
    void deveBuscarEPerguntarSoComAPerguntaMascarada() {
        var modelo = new ModeloFake();
        var busca = new BuscaFake(BONUS);

        conversar(modelo, busca).executar(
                new Solicitante("s", Perfil.ANALISTA), List.of(), "meu CPF é 123.456.789-09 e o e-mail a@b.com", t -> {});

        assertThat(busca.perguntaRecebida).isEqualTo("meu CPF é [CPF_1] e o e-mail [EMAIL_1]");
        assertThat(modelo.perguntaRecebida).contains("meu CPF é [CPF_1] e o e-mail [EMAIL_1]")
                .doesNotContain("123.456.789-09").doesNotContain("a@b.com");
    }

    @Test
    void deveMandarAoModeloAsInstrucoesDoRagEOContextoComCadaFonteNumerada() {
        var modelo = new ModeloFake("ok");

        conversar(modelo, new BuscaFake(BONUS, PIX)).executar(new Solicitante("s", Perfil.GESTOR), List.of(), "qual a meta?", t -> {});

        assertThat(modelo.perfilRecebido).isEqualTo(Perfil.GESTOR);
        assertThat(modelo.instrucoesRecebidas).isEqualTo("Use o sinal.");
        assertThat(modelo.perguntaRecebida)
                .contains("[1] Bônus 2027 (trecho 0)\nMeta de bônus da diretoria em 2027: 12%.")
                .contains("[2] PIX (trecho 3)\nLimite noturno do PIX: R$ 1.000.")
                .endsWith("Pergunta: qual a meta?");
    }

    @Test
    void deveDevolverAsFontesEAVersaoDoPromptDoRagQuandoHaContexto() {
        var resultado = conversar(new ModeloFake("a [1][2]"), new BuscaFake(BONUS, PIX))
                .executar(new Solicitante("s", Perfil.GESTOR), List.of(), "p", t -> {});

        assertThat(resultado.modelo()).isEqualTo("modelo-x");
        assertThat(resultado.uso()).isEqualTo(new Uso(12, 3));
        assertThat(resultado.versaoDoPrompt()).isEqualTo("rag-v1");
        assertThat(resultado.fontes()).containsExactly(BONUS, PIX);
        assertThat(resultado.respondidaSemModelo()).isFalse();
        assertThat(resultado.servidaDoCache()).isFalse();
    }

    @Test
    void deveExplicarSemContextoQuandoABuscaNaoAchaNada() {
        var modelo = new ModeloFake("O RH ", "confirma.");
        var recebidos = new ArrayList<String>();

        var resultado = conversar(modelo, new BuscaFake()).executar(new Solicitante("s", Perfil.ANALISTA), List.of(), "oi", recebidos::add);

        assertThat(modelo.instrucoesRecebidas).isEqualTo("Explique.");
        assertThat(modelo.perguntaRecebida).isEqualTo("Pergunta: oi");
        assertThat(recebidos).containsExactly("O RH confirma.");
        assertThat(resultado).isEqualTo(new ResultadoDaConversa("modelo-x", "rag-v1", new Uso(12, 3), List.of(), List.of(), false, false, false, Optional.empty(), OrigemDaResposta.NAO_ENCONTRADA));
    }

    @Test
    void naoDeveMandarAoModeloOTrechoAbaixoDoMinimo() {
        var modelo = new ModeloFake();
        var fraca = new Fonte("doc-3", "Refeitório", 0, 0.59, "Horário do refeitório.");

        var resultado = conversar(modelo, new BuscaFake(fraca)).executar(new Solicitante("s", Perfil.GESTOR), List.of(), "meta?", t -> {});

        assertThat(modelo.perguntaRecebida).doesNotContain("refeitório");
        assertThat(resultado.origem()).isEqualTo(OrigemDaResposta.NAO_ENCONTRADA);
        assertThat(resultado.fontes()).isEmpty();
    }

    @Test
    void deveChamarOModeloQuandoOMelhorScoreEstaExatamenteNoMinimo() {
        var modelo = new ModeloFake("ok");
        var noLimite = new Fonte("doc-1", "Bônus", 0, SCORE_MINIMO, "Meta de bônus.");

        var resultado = conversar(modelo, new BuscaFake(noLimite)).executar(new Solicitante("s", Perfil.GESTOR), List.of(), "meta?", t -> {});

        assertThat(modelo.perguntaRecebida).isNotNull();
        assertThat(resultado.respondidaSemModelo()).isFalse();
        assertThat(resultado.fontes()).containsExactly(noLimite);
    }

    @Test
    void deveDeixarForaDoContextoEDasFontesOsTrechosAbaixoDoMinimo() {
        var modelo = new ModeloFake("ok");
        var fraca = new Fonte("doc-3", "Refeitório", 0, 0.2, "Horário do refeitório.");

        var resultado = conversar(modelo, new BuscaFake(BONUS, fraca)).executar(new Solicitante("s", Perfil.GESTOR), List.of(), "meta?", t -> {});

        assertThat(resultado.fontes()).containsExactly(BONUS);
        assertThat(modelo.perguntaRecebida).doesNotContain("Refeitório");
    }
}
