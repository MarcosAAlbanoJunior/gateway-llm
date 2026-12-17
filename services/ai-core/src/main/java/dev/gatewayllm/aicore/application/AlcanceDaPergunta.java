package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Perfil;

/** Porta de saída que diz se poucos trechos bastam para a pergunta (ADR-0026). */
public interface AlcanceDaPergunta {

    /**
     * Verdadeiro quando ela pede uma lista, um resumo, uma comparação ou um tema inteiro.
     *
     * @param pergunta já mascarada, como o usuário a escreveu
     */
    boolean ampla(Perfil perfil, String pergunta);
}
