package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.MascaradorDePii;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Caso de uso do chat com RAG (§5.2): mascara a pergunta, busca os trechos que os grupos do perfil
 * permitem e responde com os que passam do score mínimo como contexto, devolvendo as fontes. Sem
 * nenhum trecho acima do mínimo, responde que não encontrou, sem chamar o modelo (ADR-0006).
 *
 * <p>Numa conversa em andamento, acha antes o assunto que falta na pergunta. Ele vai na frente dela na
 * busca e numa linha própria para o modelo que responde. As palavras do usuário não mudam (ADR-0021).
 */
public final class Conversar {

    /** Resposta sem modelo quando nenhum trecho permitido passa do score mínimo. */
    public static final String NAO_ENCONTREI = "Não encontrei informação sobre isso nos documentos.";

    private final ModeloDeChat modelo;
    private final BuscaDeTrechos busca;
    private final AssuntoDaPergunta assuntoDaPergunta;
    private final ParametrosDoRag parametros;

    public Conversar(
            ModeloDeChat modelo, BuscaDeTrechos busca, AssuntoDaPergunta assuntoDaPergunta, ParametrosDoRag parametros) {
        this.modelo = Objects.requireNonNull(modelo);
        this.busca = Objects.requireNonNull(busca);
        this.assuntoDaPergunta = Objects.requireNonNull(assuntoDaPergunta);
        this.parametros = Objects.requireNonNull(parametros);
    }

    /** @param anteriores trocas da conversa, da mais antiga à mais recente; vazia na primeira pergunta */
    public ResultadoDaConversa executar(
            Solicitante solicitante, List<Troca> anteriores, String pergunta, Consumer<String> aoReceberTrecho) {
        // Só texto mascarado segue adiante (ADR-0015). A numeração é uma só: dois CPFs não viram o mesmo marcador.
        var textos = new ArrayList<String>();
        textos.add(pergunta);
        anteriores.forEach(t -> textos.addAll(List.of(t.pergunta(), t.resposta())));
        List<String> mascarados = MascaradorDePii.mascararJuntos(textos);
        String mascarada = mascarados.getFirst();
        var conversa = new ArrayList<Troca>();
        for (int i = 1; i < mascarados.size(); i += 2) {
            conversa.add(new Troca(mascarados.get(i), mascarados.get(i + 1)));
        }
        var perfil = solicitante.perfil();
        Optional<String> assunto = assuntoQueFalta(perfil, conversa, mascarada);
        String buscada = assunto.map(a -> a + ": " + mascarada).orElse(mascarada);
        List<Fonte> fontes = busca.buscar(perfil, buscada, perfil.gruposDeAcesso(), parametros.topK()).stream()
                .filter(f -> f.score() >= parametros.scoreMinimo())
                .toList();
        if (fontes.isEmpty()) {
            aoReceberTrecho.accept(NAO_ENCONTREI);
            // Nenhum modelo respondeu: model vazio e uso zerado.
            return new ResultadoDaConversa("", parametros.versaoDoPrompt(), new Uso(0, 0), List.of(), true, false, assunto);
        }
        RespostaDoModelo resposta =
                modelo.responder(perfil, parametros.instrucoes(), comContexto(fontes, assunto, mascarada), aoReceberTrecho);
        return new ResultadoDaConversa(
                resposta.modelo(), parametros.versaoDoPrompt(), resposta.uso(), fontes, false, false, assunto);
    }

    private Optional<String> assuntoQueFalta(Perfil perfil, List<Troca> anteriores, String pergunta) {
        if (anteriores.isEmpty()) {
            return Optional.empty();
        }
        try {
            return assuntoDaPergunta.queFalta(perfil, anteriores, pergunta);
        } catch (RuntimeException e) {
            // O assunto melhora a busca, mas não é condição para responder. O erro fica no span da chamada.
            return Optional.empty();
        }
    }

    /**
     * Contexto numerado na ordem da busca, para o modelo citar as fontes por número, e a pergunta no fim.
     * O assunto vai numa linha própria: colado na pergunta, o modelo negava o que o contexto diz (ADR-0021).
     */
    static String comContexto(List<Fonte> fontes, Optional<String> assunto, String pergunta) {
        var texto = new StringBuilder("Contexto:\n\n");
        for (int i = 0; i < fontes.size(); i++) {
            Fonte f = fontes.get(i);
            texto.append('[').append(i + 1).append("] ").append(f.titulo())
                    .append(" (trecho ").append(f.indiceDoTrecho()).append(")\n")
                    .append(f.trecho()).append("\n\n");
        }
        assunto.ifPresent(a -> texto.append("Assunto da conversa: ").append(a).append('\n'));
        return texto.append("Pergunta: ").append(pergunta).toString();
    }
}
