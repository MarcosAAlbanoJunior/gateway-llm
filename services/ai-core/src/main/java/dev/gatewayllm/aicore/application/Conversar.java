package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.MascaradorDePii;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Caso de uso do chat com RAG (§5.2): mascara a pergunta, busca os trechos que os grupos do perfil
 * permitem e responde com eles como contexto, devolvendo as fontes. Sem nenhum trecho, ainda pergunta
 * direto ao modelo, como no chat simples.
 */
public final class Conversar {

    /** Prompt de sistema do chat sem contexto; a versão dele é {@link #VERSAO_DO_PROMPT}. */
    public static final String INSTRUCOES =
            "Você é um assistente interno. Responda em português, de forma direta e curta.";

    public static final String VERSAO_DO_PROMPT = "chat-v1";

    private final ModeloDeChat modelo;
    private final BuscaDeTrechos busca;
    private final ParametrosDoRag parametros;

    public Conversar(ModeloDeChat modelo, BuscaDeTrechos busca, ParametrosDoRag parametros) {
        this.modelo = Objects.requireNonNull(modelo);
        this.busca = Objects.requireNonNull(busca);
        this.parametros = Objects.requireNonNull(parametros);
    }

    public ResultadoDaConversa executar(Solicitante solicitante, String pergunta, Consumer<String> aoReceberTrecho) {
        // Só a pergunta mascarada segue adiante (ADR-0015).
        String mascarada = MascaradorDePii.mascarar(pergunta);
        var perfil = solicitante.perfil();
        List<Fonte> fontes = busca.buscar(perfil, mascarada, perfil.gruposDeAcesso(), parametros.topK());
        if (fontes.isEmpty()) {
            RespostaDoModelo resposta = modelo.responder(perfil, INSTRUCOES, mascarada, aoReceberTrecho);
            return new ResultadoDaConversa(resposta.modelo(), VERSAO_DO_PROMPT, resposta.uso(), List.of(), false, false);
        }
        RespostaDoModelo resposta =
                modelo.responder(perfil, parametros.instrucoes(), comContexto(fontes, mascarada), aoReceberTrecho);
        return new ResultadoDaConversa(resposta.modelo(), parametros.versaoDoPrompt(), resposta.uso(), fontes, false, false);
    }

    /** Contexto numerado na ordem da busca, para o modelo citar as fontes por número, e a pergunta no fim. */
    static String comContexto(List<Fonte> fontes, String pergunta) {
        var texto = new StringBuilder("Contexto:\n\n");
        for (int i = 0; i < fontes.size(); i++) {
            Fonte f = fontes.get(i);
            texto.append('[').append(i + 1).append("] ").append(f.titulo())
                    .append(" (trecho ").append(f.indiceDoTrecho()).append(")\n")
                    .append(f.trecho()).append("\n\n");
        }
        return texto.append("Pergunta: ").append(pergunta).toString();
    }
}
