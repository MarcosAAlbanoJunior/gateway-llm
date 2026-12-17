package dev.gatewayllm.aicore.application;

import java.util.Objects;

/**
 * Parâmetros da resposta com contexto, vindos de configuração.
 *
 * @param topK quantos trechos a busca devolve
 * @param scoreMinimo trecho abaixo dele não entra no contexto; sem nenhum acima, o tipo da pergunta decide (ADR-0023)
 * @param versaoDoPrompt versão das instruções, que vai no evento final ({@code promptVersion})
 * @param instrucoes prompt de sistema quando há contexto e a pergunta é na negativa
 * @param instrucoesGerais prompt de sistema da conversa e das perguntas gerais, sem contexto (ADR-0023)
 * @param instrucoesComSinal prompt de sistema nas outras perguntas com contexto: pede {@code SEM_RESPOSTA} quando ele
 *     não responde (ADR-0024)
 * @param instrucoesSemBase prompt de sistema da pergunta sobre a empresa que os documentos não respondem (ADR-0024)
 * @param limites até onde ir quando os primeiros trechos não bastam (ADR-0026)
 */
public record ParametrosDoRag(
        int topK,
        double scoreMinimo,
        String versaoDoPrompt,
        String instrucoes,
        String instrucoesGerais,
        String instrucoesComSinal,
        String instrucoesSemBase,
        LimitesDaPesquisa limites) {

    public ParametrosDoRag {
        if (topK < 1) {
            throw new IllegalArgumentException("topK deve ser ao menos 1");
        }
        if (limites.trechos() < topK) {
            throw new IllegalArgumentException("o limite de trechos não pode ser menor que topK");
        }
        Objects.requireNonNull(versaoDoPrompt, "versaoDoPrompt");
        Objects.requireNonNull(instrucoes, "instrucoes");
        Objects.requireNonNull(instrucoesGerais, "instrucoesGerais");
        Objects.requireNonNull(instrucoesComSinal, "instrucoesComSinal");
        Objects.requireNonNull(instrucoesSemBase, "instrucoesSemBase");
    }
}
