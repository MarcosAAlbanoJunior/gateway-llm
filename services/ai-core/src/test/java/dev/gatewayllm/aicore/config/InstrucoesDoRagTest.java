package dev.gatewayllm.aicore.config;

import static org.assertj.core.api.Assertions.assertThat;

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
}
