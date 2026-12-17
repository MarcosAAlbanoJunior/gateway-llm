package dev.gatewayllm.aicore.adapter.out.litellm;

import java.time.Duration;

/** Os limites padrão do application.properties, para os testes e as avaliações que montam o adapter à mão. */
public final class LimitesDeTeste {

    public static final LiteLlmPropriedades.Limites PADRAO =
            new LiteLlmPropriedades.Limites(Duration.ofSeconds(120), 0, Duration.ofSeconds(120), 0);

    private LimitesDeTeste() {}
}
