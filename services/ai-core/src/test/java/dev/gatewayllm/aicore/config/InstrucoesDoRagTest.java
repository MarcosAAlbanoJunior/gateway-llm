package dev.gatewayllm.aicore.config;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.domain.ExplicacaoSemBase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;

class InstrucoesDoRagTest {

    /** O Spring Boot lê .properties em ISO-8859-1: as instruções chegavam ao modelo como "VocÃª Ã©". */
    @Test
    void asInstrucoesDevemChegarComOsAcentosCertos() {
        var ambiente = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(ambiente);

        assertThat(ambiente.getProperty("gateway.rag.instrucoes"))
                .startsWith("Você é um assistente interno. Responda em português, de forma direta e curta, usando")
                .endsWith("diga que não sabe; não use conhecimento próprio.")
                .doesNotContain("Ã");
    }

    /** O modelo repete os exemplos: um que não passasse na conferência viraria sempre o texto fixo (ADR-0024). */
    @Test
    void osExemplosDaExplicacaoDevemPassarNaConferencia() {
        var ambiente = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(ambiente);
        String instrucoes = ambiente.getRequiredProperty("gateway.rag.instrucoes-sem-base");
        var linhas = instrucoes.substring(instrucoes.indexOf("Exemplos:")).lines().skip(1).toList();

        assertThat(linhas).hasSizeGreaterThanOrEqualTo(6);
        for (int i = 0; i + 1 < linhas.size(); i += 2) {
            assertThat(ExplicacaoSemBase.podeSair(linhas.get(i + 1), linhas.get(i))).as(linhas.get(i + 1)).isTrue();
        }
    }
}
