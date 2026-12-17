package dev.gatewayllm.aicore.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FiltroDoSinalTest {

    private final List<String> entregues = new ArrayList<>();

    private boolean respondeu(boolean segurarTudo, String... trechos) {
        var filtro = new FiltroDoSinal(entregues::add, segurarTudo);
        List.of(trechos).forEach(filtro);
        return filtro.respondeu();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SEM_RESPOSTA", "**SEM_RESPOSTA**", "\"sem_resposta\"", "O contexto não trata disso. SEM_RESPOSTA", "",
        "O auxílio não é mencionado no contexto.", "Não está especificado.", "Não é possível responder com o contexto.",
        "Os documentos não contêm informações sobre isso.", "Não sabe [1].", "Não, o contexto não menciona academia.",
        "Não há informações sobre isso.", "Não encontrei nada sobre isso."
    })
    void deveSegurarARecusa(String resposta) {
        assertThat(respondeu(true, resposta)).isFalse();
        assertThat(entregues).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Não há carência para consultas. [1]", "Não precisa informar o gestor. [1]", "Não, a empresa paga internet. [1]",
        "Não consta na fatura do colaborador. [1]"
    })
    void deveEntregarARespostaQueNega(String resposta) {
        assertThat(respondeu(true, resposta)).isTrue();
        assertThat(entregues).containsExactly(resposta);
    }

    @Test
    void deveEntregarAosPoucosOQueNaoPareceRecusa() {
        assertThat(respondeu(false, "S", "ão ", "R$ 650", " por filho.")).isTrue();
        assertThat(entregues).containsExactly("São ", "R$ 650", " por filho.");
    }

    @Test
    void deveSegurarOQueComecaComoRecusaMesmoSemSegurarTudo() {
        assertThat(respondeu(false, "**SEM", "_RESPOSTA**")).isFalse();
        assertThat(respondeu(false, "Sinto muito,", " não encontrei essa informação.")).isFalse();
        assertThat(respondeu(false, "O con", "texto não trata disso.", " SEM_RESPOSTA")).isFalse();
        assertThat(entregues).isEmpty();
    }
}
