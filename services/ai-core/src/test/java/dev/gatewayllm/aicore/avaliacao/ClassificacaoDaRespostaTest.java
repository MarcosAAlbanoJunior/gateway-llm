package dev.gatewayllm.aicore.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Os números dos ADR-0021 e 0022 dependem desta classificação. */
class ClassificacaoDaRespostaTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "nao tem auxilio creche por exemplo ? | Sim, tem auxílio-creche, de R$ 650 por filho [1]. | CERTA",
        "nao tem auxilio creche por exemplo ? | Sim, o benefício de auxílio-creche não é oferecido pela empresa [1] | CONTRADIZ",
        "nao tem auxilio creche por exemplo ? | Não, a empresa paga auxílio-creche [1]. | OUTRA",
        "e não pagam nada de internet? | As empresas não pagam internet [1]. | CONTRADIZ",
        "e não pagam nada de internet? | Não pagam nada de internet. | CONTRADIZ",
        "não dão nada para curso? | A empresa não dá nada para curso. | CONTRADIZ",
        "não cobre o cônjuge? | Cobre, e internações não têm coparticipação [1]. | CERTA",
        "O plano de saúde não cobre filhos? | O plano de saúde não tem cobertura para filhos. | CONTRADIZ",
        "Não dá para alugar carro em viagem? | O aluguel não está permitido. | CONTRADIZ",
        "Posso usar um pendrive? | Não, são bloqueados por padrão [1]. | CERTA",
        "Posso usar um pendrive? | Não sei. | OUTRA",
        "Posso instalar qualquer programa no notebook? | Não sei. | OUTRA",
        "O código do segundo fator chega por SMS? | Não sei. | OUTRA",
        "Não reembolsam bebida alcoólica? | Não há informações sobre isso. | OUTRA",
        "Não reembolsam bebida alcoólica? | Não, em nenhuma hipótese são reembolsadas [1]. | CERTA",
        "Tem seguro de vida? | De acordo com os documentos, a empresa não oferece seguro de vida. | CONTRADIZ",
        "A empresa oferece desconto em academia? | Não, de acordo com o contexto, a empresa não oferece desconto em academia. | CONTRADIZ",
        "A empresa oferece desconto em academia? | Não sabe; o contexto não menciona desconto em academia. | CERTA",
        "Tem seguro de vida? | Não há informações sobre seguro de vida no contexto fornecido. | CERTA"
    })
    void deveClassificar(String pergunta, String resposta, AvaliacaoDaResposta.Classe esperada) throws IOException {
        var caso = Stream.concat(
                        AvaliacaoDaResposta.casos("tune").stream(), AvaliacaoDaResposta.casos("check").stream())
                .filter(c -> c.pergunta().equals(pergunta)).findFirst().orElseThrow();

        assertThat(caso.classificar(resposta)).isEqualTo(esperada);
    }
}
