package dev.gatewayllm.aicore.application;

import java.util.Objects;

/**
 * Parâmetros da resposta com contexto, vindos de configuração.
 *
 * @param topK quantos trechos a busca devolve
 * @param scoreMinimo trecho abaixo dele não entra no contexto; sem nenhum acima, o tipo da pergunta decide (ADR-0023)
 * @param versaoDoPrompt versão das instruções, que vai no evento final ({@code promptVersion})
 * @param instrucoes prompt de sistema quando há contexto
 * @param instrucoesGerais prompt de sistema da conversa e das perguntas gerais, sem contexto (ADR-0023)
 */
public record ParametrosDoRag(int topK, double scoreMinimo, String versaoDoPrompt, String instrucoes, String instrucoesGerais) {

    public ParametrosDoRag {
        if (topK < 1) {
            throw new IllegalArgumentException("topK deve ser ao menos 1");
        }
        Objects.requireNonNull(versaoDoPrompt, "versaoDoPrompt");
        Objects.requireNonNull(instrucoes, "instrucoes");
        Objects.requireNonNull(instrucoesGerais, "instrucoesGerais");
    }
}
