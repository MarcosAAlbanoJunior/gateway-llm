package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.ArrayList;
import java.util.List;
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

    @Test
    void deveRepassarOsTrechosDoModeloEmOrdem() {
        var modelo = new ModeloFake("Olá", ", ", "mundo");
        var recebidos = new ArrayList<String>();

        new Conversar(modelo).executar(new Solicitante("sub-1", Perfil.ANALISTA), "oi?", recebidos::add);

        assertThat(recebidos).containsExactly("Olá", ", ", "mundo");
    }

    @Test
    void deveChamarOModeloComOPerfilDoSolicitanteEAPergunta() {
        var modelo = new ModeloFake();

        new Conversar(modelo).executar(new Solicitante("sub-2", Perfil.GESTOR), "qual o limite?", t -> {});

        assertThat(modelo.perfilRecebido).isEqualTo(Perfil.GESTOR);
        assertThat(modelo.perguntaRecebida).isEqualTo("qual o limite?");
        assertThat(modelo.instrucoesRecebidas).isEqualTo(Conversar.INSTRUCOES);
    }

    @Test
    void deveMandarAoModeloSoAPerguntaMascarada() {
        var modelo = new ModeloFake();

        new Conversar(modelo).executar(
                new Solicitante("s", Perfil.ANALISTA), "meu CPF é 123.456.789-09 e o e-mail a@b.com", t -> {});

        assertThat(modelo.perguntaRecebida).isEqualTo("meu CPF é [CPF_1] e o e-mail [EMAIL_1]");
    }

    @Test
    void deveDevolverOModeloOUsoEAVersaoDoPromptSemFontesNaFase1() {
        var resultado = new Conversar(new ModeloFake("a")).executar(new Solicitante("s", Perfil.ANALISTA), "p", t -> {});

        assertThat(resultado.modelo()).isEqualTo("modelo-x");
        assertThat(resultado.uso()).isEqualTo(new Uso(12, 3));
        assertThat(resultado.versaoDoPrompt()).isEqualTo("chat-v1");
        assertThat(resultado.fontes()).isEmpty();
        assertThat(resultado.respondidaSemModelo()).isFalse();
        assertThat(resultado.servidaDoCache()).isFalse();
    }
}
