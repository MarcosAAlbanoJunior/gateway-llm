package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.MascaradorDePii;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Caso de uso do chat com RAG (§5.2): mascara a pergunta, busca os trechos que os grupos do perfil
 * permitem e responde com os que passam do score mínimo como contexto, devolvendo as fontes. Sem
 * nenhum trecho acima do mínimo, responde que não encontrou, sem chamar o modelo (ADR-0006).
 */
public final class Conversar {

    /** Resposta sem modelo quando nenhum trecho permitido passa do score mínimo. */
    public static final String NAO_ENCONTREI = "Não encontrei informação sobre isso nos documentos.";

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
        List<Fonte> fontes = busca.buscar(perfil, mascarada, perfil.gruposDeAcesso(), parametros.topK()).stream()
                .filter(f -> f.score() >= parametros.scoreMinimo())
                .toList();
        if (fontes.isEmpty()) {
            aoReceberTrecho.accept(NAO_ENCONTREI);
            // Nenhum modelo respondeu: model vazio e uso zerado.
            return new ResultadoDaConversa("", parametros.versaoDoPrompt(), new Uso(0, 0), List.of(), true, false);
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
