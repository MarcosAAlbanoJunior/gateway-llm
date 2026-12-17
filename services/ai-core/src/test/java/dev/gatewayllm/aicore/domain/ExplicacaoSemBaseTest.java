package dev.gatewayllm.aicore.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExplicacaoSemBaseTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "São 30 dias.", "Custa R$ 50,00.", "São trinta dias.", "Paga-se em duas parcelas.", "Sai até novembro.",
        "Sai em Março.", "Está no artigo quinto.", "Segundo a Lei nº tal, é obrigatório.", "A CLT garante isso.",
        "O prazo é de um mês.", "Costuma ser uma semana.", "Desconta metade.", "É um terço do salário.",
        "Até o quinto dia útil.", "Equivale a vinte por cento.", "Custa mil reais.", "É o dobro da hora.",
        "É garantido por lei.", "Sai no dia útil seguinte.", "Cai em alguns dias úteis.", "É pago no final do mês."
    })
    void deveAcharNumeroDataOuLeiQueNaoEstaNaPergunta(String resposta) {
        assertThat(ExplicacaoSemBase.podeSair(resposta, "quando sai?")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "O RH pode confirmar como funciona na empresa.", "É um benefício que algumas empresas oferecem.",
        "Uma empresa pode ou não oferecer.", "Em primeiro lugar, fale com o RH.", "- fale com o RH\n- veja o portal",
        "1. Fale com o RH.\n2. Aguarde.", "Costuma sair no fim do ano.", "Leia o comunicado."
    })
    void deveAceitarAExplicacaoSemDados(String resposta) {
        assertThat(ExplicacaoSemBase.podeSair(resposta, "quando sai?")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "O auxílio é um benefício oferecido pela empresa. O RH confirma.", "A empresa não oferece isso.",
        "Nossa empresa paga o curso.", "O horário é definido pela empresa. Fale com o RH.", "Na empresa, é permitido.", "A política da empresa permite animais.", ""
    })
    void naoDeveDeixarSairUmaFraseSobreAEmpresa(String resposta) {
        assertThat(ExplicacaoSemBase.podeSair(resposta, "tem?")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Isso depende da política da empresa.", "Varia com o tamanho da empresa.", "Pode ou não ser oferecido pela empresa.",
        "O diretor cuida do orçamento da empresa.", "Em geral, é uma ajuda. Muitas empresas oferecem."
    })
    void deveAceitarOQueNaoAfirmaNadaSobreAEmpresa(String resposta) {
        assertThat(ExplicacaoSemBase.podeSair(resposta, "tem?")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "A Yasmin Rocha trabalha no marketing. O RH confirma.", "Yasmin Rocha é analista.", "Yasmin trabalha no marketing.",
        "Quem cuida disso é a Renata.", "No Brasil, é obrigatório."
    })
    void naoDeveDeixarSairUmNomeForaDaFraseDoRh(String resposta) {
        assertThat(ExplicacaoSemBase.podeSair(resposta, "onde a Yasmin Rocha trabalha?")).isFalse();
    }

    @Test
    void deveAceitarSiglaENomeNaFraseQueIndicaORh() {
        assertThat(ExplicacaoSemBase.podeSair(
                "O limite do TED muda de banco para banco. O RH pode confirmar a área da Yasmin Rocha.", "e o TED?")).isTrue();
    }

    /** Cada caso saía antes da revisão da #55. */
    @ParameterizedTest
    @ValueSource(strings = {
        "A Yasmin Rocha é gerente de RH.", "Sim, a empresa oferece esse benefício, e o RH pode confirmar.",
        "O RH pode confirmar que a empresa oferece.", "Costuma ser de quatrocentos reais.", "São novecentos reais.",
        "A empresa paga o curso, e o valor varia com o cargo.", "Sim, você pode levar o cachorro. O RH pode confirmar.",
        "Você tem direito a isso.", "Aqui é permitido.", "É proibido.", "Murilo é analista de dados. O RH confirma.",
        "Murilo trabalha com dados.", "- A empresa oferece convênio\n- Fale com o RH"
    })
    void naoDeveDeixarSairUmaAfirmacaoEscondida(String resposta) {
        assertThat(ExplicacaoSemBase.podeSair(resposta, "qual o cargo do murilo?")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Em muitas empresas, é permitido. O RH pode confirmar.", "Não tenho essa informação. O RH pode confirmar o contato dela.",
        "Isso é comum em muitas empresas.", "Vale conversar com o gestor. Fale com o RH para confirmar.",
        "O valor varia conforme o que a empresa oferece."
    })
    void deveAceitarAExplicacaoGeralComumDoModelo(String resposta) {
        assertThat(ExplicacaoSemBase.podeSair(resposta, "tem?")).isTrue();
    }

    @Test
    void aMaiusculaNoComecoDaPerguntaNaoEUmNome() {
        assertThat(ExplicacaoSemBase.podeSair("Em geral, o pagamento é mensal. O RH confirma.", "Em que dia sai o pagamento?")).isTrue();
    }

    @Test
    void naoDeveDeixarSairTextoEmOutroAlfabeto() {
        assertThat(ExplicacaoSemBase.podeSair("O benefício 让我继续 varia.", "tem?")).isFalse();
    }

    @Test
    void deveAceitarAEmpresaNaFraseQueIndicaORh() {
        assertThat(ExplicacaoSemBase.podeSair(
                "Algumas empresas ajudam com isso. O RH pode confirmar se a empresa oferece.", "tem?")).isTrue();
    }

    @Test
    void deveAceitarODadoQueOUsuarioEscreveu() {
        assertThat(ExplicacaoSemBase.podeSair("O RH confirma se são 30 dias.", "são 30 dias?")).isTrue();
        assertThat(ExplicacaoSemBase.podeSair("Sobre a CLT e dezembro, fale com o RH.", "a clt manda pagar em dezembro?")).isTrue();
        assertThat(ExplicacaoSemBase.podeSair("São 30 dias.", "são 3 dias?")).isFalse();
    }
}
