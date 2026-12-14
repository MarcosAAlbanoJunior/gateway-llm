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
        public void responder(Perfil perfil, String instrucoes, String pergunta, Consumer<String> aoReceberTrecho) {
            perfilRecebido = perfil;
            instrucoesRecebidas = instrucoes;
            perguntaRecebida = pergunta;
            trechos.forEach(aoReceberTrecho);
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
}
