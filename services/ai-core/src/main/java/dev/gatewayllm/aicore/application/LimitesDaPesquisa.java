package dev.gatewayllm.aicore.application;

import java.time.Duration;
import java.util.Objects;

/**
 * Até onde o chat pesquisa numa pergunta (ADR-0026).
 *
 * @param buscas quantas buscas por pergunta, contando a primeira; com 1, nenhum documento é lido inteiro
 * @param trechos quantos trechos cabem no contexto; passar da janela do modelo corta o texto sem aviso
 * @param tempo depois dele, contado do começo da pergunta, nenhuma busca nova começa
 */
public record LimitesDaPesquisa(int buscas, int trechos, Duration tempo) {

    public LimitesDaPesquisa {
        if (buscas < 1 || trechos < 1) {
            throw new IllegalArgumentException("os limites de buscas e de trechos devem ser ao menos 1");
        }
        Objects.requireNonNull(tempo, "tempo");
    }
}
