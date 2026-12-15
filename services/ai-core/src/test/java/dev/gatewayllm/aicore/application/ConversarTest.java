package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class ConversarTest {

    /** Modelo fake: devolve os trechos configurados e registra o que recebeu. */
    static final class ModeloFake implements ModeloDeChat {
        final List<String> trechos;
        Perfil perfilRecebido;
        String instrucoesRecebidas;
        String perguntaRecebida;

        ModeloFake(String... trechos) {
            this.trechos = List.of(trechos);
        }

        @Override
        public RespostaDoModelo responder(Perfil perfil, String instrucoes, String pergunta, Consumer<String> aoReceberTrecho) {
            perfilRecebido = perfil;
            instrucoesRecebidas = instrucoes;
            perguntaRecebida = pergunta;
            trechos.forEach(aoReceberTrecho);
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

        BuscaFake(Fonte... fontes) {
            this.fontes = List.of(fontes);
        }

        @Override
        public List<Fonte> buscar(Perfil perfil, String pergunta, Set<GrupoDeAcesso> grupos, int topK) {
            perfilRecebido = perfil;
            perguntaRecebida = pergunta;
            gruposRecebidos = grupos;
            topKRecebido = topK;
            return fontes;
        }
    }

    static final double SCORE_MINIMO = 0.6;
    static final ParametrosDoRag PARAMETROS =
            new ParametrosDoRag(4, SCORE_MINIMO, "rag-v1", "Responda só com base no contexto.");
    static final Fonte BONUS = new Fonte("doc-1", "Bônus 2027", 0, 0.91, "Meta de bônus da diretoria em 2027: 12%.");
    static final Fonte PIX = new Fonte("doc-2", "PIX", 3, 0.74, "Limite noturno do PIX: R$ 1.000.");

    static Conversar conversar(ModeloDeChat modelo, BuscaDeTrechos busca) {
        return new Conversar(modelo, busca, PARAMETROS);
    }

    @Test
    void deveRepassarOsTrechosDoModeloEmOrdem() {
        var modelo = new ModeloFake("Olá", ", ", "mundo");
        var recebidos = new ArrayList<String>();

        conversar(modelo, new BuscaFake(BONUS)).executar(new Solicitante("sub-1", Perfil.ANALISTA), "oi?", recebidos::add);

        assertThat(recebidos).containsExactly("Olá", ", ", "mundo");
    }

    @Test
    void deveBuscarComOsGruposDoPerfilEOTopKConfigurado() {
        var busca = new BuscaFake();

        conversar(new ModeloFake(), busca).executar(new Solicitante("s", Perfil.ANALISTA), "qual o limite?", t -> {});

        assertThat(busca.perfilRecebido).isEqualTo(Perfil.ANALISTA);
        assertThat(busca.gruposRecebidos).isEqualTo(Perfil.ANALISTA.gruposDeAcesso());
        assertThat(busca.topKRecebido).isEqualTo(4);
    }

    @Test
    void deveBuscarEPerguntarSoComAPerguntaMascarada() {
        var modelo = new ModeloFake();
        var busca = new BuscaFake(BONUS);

        conversar(modelo, busca).executar(
                new Solicitante("s", Perfil.ANALISTA), "meu CPF é 123.456.789-09 e o e-mail a@b.com", t -> {});

        assertThat(busca.perguntaRecebida).isEqualTo("meu CPF é [CPF_1] e o e-mail [EMAIL_1]");
        assertThat(modelo.perguntaRecebida).contains("meu CPF é [CPF_1] e o e-mail [EMAIL_1]")
                .doesNotContain("123.456.789-09").doesNotContain("a@b.com");
    }

    @Test
    void deveMandarAoModeloAsInstrucoesDoRagEOContextoComCadaFonteNumerada() {
        var modelo = new ModeloFake();

        conversar(modelo, new BuscaFake(BONUS, PIX)).executar(new Solicitante("s", Perfil.GESTOR), "qual a meta?", t -> {});

        assertThat(modelo.perfilRecebido).isEqualTo(Perfil.GESTOR);
        assertThat(modelo.instrucoesRecebidas).isEqualTo("Responda só com base no contexto.");
        assertThat(modelo.perguntaRecebida)
                .contains("[1] Bônus 2027 (trecho 0)\nMeta de bônus da diretoria em 2027: 12%.")
                .contains("[2] PIX (trecho 3)\nLimite noturno do PIX: R$ 1.000.")
                .endsWith("Pergunta: qual a meta?");
    }

    @Test
    void deveDevolverAsFontesEAVersaoDoPromptDoRagQuandoHaContexto() {
        var resultado = conversar(new ModeloFake("a"), new BuscaFake(BONUS, PIX))
                .executar(new Solicitante("s", Perfil.GESTOR), "p", t -> {});

        assertThat(resultado.modelo()).isEqualTo("modelo-x");
        assertThat(resultado.uso()).isEqualTo(new Uso(12, 3));
        assertThat(resultado.versaoDoPrompt()).isEqualTo("rag-v1");
        assertThat(resultado.fontes()).containsExactly(BONUS, PIX);
        assertThat(resultado.respondidaSemModelo()).isFalse();
        assertThat(resultado.servidaDoCache()).isFalse();
    }

    @Test
    void deveResponderNaoEncontreiSemChamarOModeloQuandoABuscaNaoAchaNada() {
        var modelo = new ModeloFake("não deveria aparecer");
        var recebidos = new ArrayList<String>();

        var resultado = conversar(modelo, new BuscaFake()).executar(new Solicitante("s", Perfil.ANALISTA), "oi", recebidos::add);

        assertThat(modelo.perguntaRecebida).as("o modelo não pode ser chamado").isNull();
        assertThat(recebidos).containsExactly(Conversar.NAO_ENCONTREI);
        assertThat(resultado).isEqualTo(new ResultadoDaConversa("", "rag-v1", new Uso(0, 0), List.of(), true, false));
    }

    @Test
    void deveResponderNaoEncontreiSemChamarOModeloQuandoOMelhorScoreFicaAbaixoDoMinimo() {
        var modelo = new ModeloFake();
        var fraca = new Fonte("doc-3", "Refeitório", 0, 0.59, "Horário do refeitório.");

        var resultado = conversar(modelo, new BuscaFake(fraca)).executar(new Solicitante("s", Perfil.GESTOR), "meta?", t -> {});

        assertThat(modelo.perguntaRecebida).isNull();
        assertThat(resultado.respondidaSemModelo()).isTrue();
        assertThat(resultado.fontes()).isEmpty();
    }

    @Test
    void deveChamarOModeloQuandoOMelhorScoreEstaExatamenteNoMinimo() {
        var modelo = new ModeloFake("ok");
        var noLimite = new Fonte("doc-1", "Bônus", 0, SCORE_MINIMO, "Meta de bônus.");

        var resultado = conversar(modelo, new BuscaFake(noLimite)).executar(new Solicitante("s", Perfil.GESTOR), "meta?", t -> {});

        assertThat(modelo.perguntaRecebida).isNotNull();
        assertThat(resultado.respondidaSemModelo()).isFalse();
        assertThat(resultado.fontes()).containsExactly(noLimite);
    }

    @Test
    void deveDeixarForaDoContextoEDasFontesOsTrechosAbaixoDoMinimo() {
        var modelo = new ModeloFake("ok");
        var fraca = new Fonte("doc-3", "Refeitório", 0, 0.2, "Horário do refeitório.");

        var resultado = conversar(modelo, new BuscaFake(BONUS, fraca)).executar(new Solicitante("s", Perfil.GESTOR), "meta?", t -> {});

        assertThat(resultado.fontes()).containsExactly(BONUS);
        assertThat(modelo.perguntaRecebida).doesNotContain("Refeitório");
    }
}
