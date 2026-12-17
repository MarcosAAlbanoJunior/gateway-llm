package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.ExplicacaoSemBase;
import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.MascaradorDePii;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Caso de uso do chat com RAG (§5.2): mascara a pergunta, busca os trechos que os grupos do perfil
 * permitem e responde com os que passam do score mínimo como contexto, devolvendo os citados. Sem
 * trecho que responda, o tipo da pergunta decide (ADR-0023): a geral e a conversa o modelo responde com o que
 * sabe; a da empresa recebe uma explicação em termos gerais, conferida antes de sair (ADR-0024).
 *
 * <p>Quando a pergunta é ampla, ou os trechos achados não respondem, lê inteiro o documento em que eles estão antes
 * de responder ou de desistir (ADR-0026).
 *
 * <p>Numa conversa em andamento, acha antes o assunto que falta na pergunta. Ele vai na frente dela na
 * busca e numa linha própria para o modelo que responde. As palavras do usuário não mudam (ADR-0021).
 */
public final class Conversar {

    /** No lugar da explicação que não passou na conferência. */
    public static final String NAO_ENCONTREI = "Não encontrei isso nos documentos. O RH pode confirmar como funciona na empresa.";
    /** "Não tem auxílio?", e não "o que acontece se eu não entregar?". */
    private static final Pattern NA_NEGATIVA = Pattern.compile("(?iu)^(?:(?!\\b(?:se|que|quando|quem|qual|quais|como|onde|porque"
            + "|quant[oa]s?)\\b).)*?\\b(?:n[aã]o|nem|nunca|nenhuma?)\\b");

    private final ModeloDeChat modelo;
    private final BuscaDeTrechos busca;
    private final AssuntoDaPergunta assuntoDaPergunta;
    private final ClassificadorDePergunta classificador;
    private final AlcanceDaPergunta alcance;
    private final ParametrosDoRag parametros;
    private final InstantSource relogio;

    public Conversar(
            ModeloDeChat modelo,
            BuscaDeTrechos busca,
            AssuntoDaPergunta assuntoDaPergunta,
            ClassificadorDePergunta classificador,
            AlcanceDaPergunta alcance,
            ParametrosDoRag parametros,
            InstantSource relogio) {
        this.modelo = Objects.requireNonNull(modelo);
        this.busca = Objects.requireNonNull(busca);
        this.assuntoDaPergunta = Objects.requireNonNull(assuntoDaPergunta);
        this.classificador = Objects.requireNonNull(classificador);
        this.alcance = Objects.requireNonNull(alcance);
        this.relogio = Objects.requireNonNull(relogio);
        this.parametros = Objects.requireNonNull(parametros);
    }

    /** @param anteriores trocas da conversa, da mais antiga à mais recente; vazia na primeira pergunta */
    public ResultadoDaConversa executar(
            Solicitante solicitante, List<Troca> anteriores, String pergunta, Consumer<String> aoReceberTrecho) {
        Instant inicio = relogio.instant();
        // Só texto mascarado segue adiante (ADR-0015). A numeração é uma só: dois CPFs não viram o mesmo marcador.
        var textos = new ArrayList<String>();
        textos.add(pergunta);
        anteriores.forEach(t -> textos.addAll(List.of(t.pergunta(), t.resposta())));
        List<String> mascarados = MascaradorDePii.mascararJuntos(textos);
        String mascarada = mascarados.getFirst();
        var conversa = new ArrayList<Troca>();
        for (int i = 1; i < mascarados.size(); i += 2) {
            conversa.add(new Troca(mascarados.get(i), mascarados.get(i + 1), anteriores.get(i / 2).sobreAEmpresa()));
        }
        var perfil = solicitante.perfil();
        Optional<String> assunto = assuntoQueFalta(perfil, conversa, mascarada);
        String buscada = assunto.map(a -> a + ": " + mascarada).orElse(mascarada);
        var pesquisa = new Pesquisa(busca, perfil, buscada, parametros, inicio, relogio);
        List<Fonte> achados = pesquisa.primeira();
        boolean ampla = !achados.isEmpty() && ampla(perfil, mascarada);
        List<Fonte> contexto = ampla ? pesquisa.ampliada(achados) : achados;
        var resultado = pelosDocumentos(perfil, mascarada, assunto, contexto, pesquisa, ampla, aoReceberTrecho);
        if (resultado.isEmpty() && !achados.isEmpty()) {
            // A outra forma, antes de desistir: às vezes o modelo se perde no documento inteiro, e às vezes faltou trecho.
            List<Fonte> outro = ampla ? achados : pesquisa.ampliada(achados);
            if (!Set.copyOf(outro).equals(Set.copyOf(contexto))) {
                resultado = pelosDocumentos(perfil, mascarada, assunto, outro, pesquisa, ampla, aoReceberTrecho);
            }
        }
        return resultado.orElseGet(() -> semResposta(
                perfil, conversa, mascarada, buscada, pesquisa.recuperados(), ampla && pesquisa.cortada(), assunto, aoReceberTrecho));
    }

    private boolean ampla(Perfil perfil, String pergunta) {
        try {
            return alcance.ampla(perfil, pergunta);
        } catch (RuntimeException e) {
            ModeloFalhouException.relancarSeForaDoAr(e);
            // Sem saber, os trechos achados ainda respondem à maioria. O erro já foi registrado por quem chamou o modelo.
            return false;
        }
    }

    /** Vazio quando os trechos não respondem à pergunta; nesse caso, nada foi entregue (ADR-0024). */
    private Optional<ResultadoDaConversa> pelosDocumentos(
            Perfil perfil, String pergunta, Optional<String> assunto, List<Fonte> contexto, Pesquisa pesquisa,
            boolean ampla, Consumer<String> aoReceberTrecho) {
        if (contexto.isEmpty()) {
            return Optional.empty();
        }
        boolean naNegativa = NA_NEGATIVA.matcher(pergunta).find();
        var citacoes = new FiltroDeCitacoes(aoReceberTrecho, contexto, ampla);
        var filtro = new FiltroDoSinal(citacoes, naNegativa);
        RespostaDoModelo resposta = modelo.responder(
                perfil, naNegativa ? parametros.instrucoes() : parametros.instrucoesComSinal(),
                comContexto(contexto, assunto, pergunta), filtro);
        List<Fonte> citadas = filtro.respondeu() ? citacoes.citadas() : List.of();
        return citadas.isEmpty() ? Optional.empty() : Optional.of(new ResultadoDaConversa(
                resposta.modelo(), parametros.versaoDoPrompt(), resposta.uso(), citadas, pesquisa.recuperados(), false, false,
                ampla && pesquisa.cortada(), assunto, OrigemDaResposta.DOCUMENTOS));
    }

    private ResultadoDaConversa semResposta(
            Perfil perfil,
            List<Troca> conversa,
            String pergunta,
            String perguntaComAssunto,
            List<Fonte> recuperados,
            boolean incompleta,
            Optional<String> assunto,
            Consumer<String> aoReceberTrecho) {
        TipoDaPergunta tipo = tipoDe(perfil, perguntaComAssunto);
        if (tipo == TipoDaPergunta.EMPRESA) {
            return semBase(perfil, pergunta, recuperados, incompleta, assunto, aoReceberTrecho);
        }
        RespostaDoModelo resposta =
                modelo.responder(perfil, parametros.instrucoesGerais(), comConversa(conversa, pergunta), aoReceberTrecho);
        return new ResultadoDaConversa(
                resposta.modelo(), parametros.versaoDoPrompt(), resposta.uso(), List.of(), recuperados, false, false, false, assunto,
                tipo == TipoDaPergunta.GERAL ? OrigemDaResposta.GERAL : OrigemDaResposta.CONVERSA);
    }

    /** Confere a explicação inteira antes de entregar: não pode trazer dado da memória do modelo nem regra da empresa (ADR-0024). */
    private ResultadoDaConversa semBase(
            Perfil perfil, String pergunta, List<Fonte> recuperados, boolean incompleta, Optional<String> assunto,
            Consumer<String> aoReceberTrecho) {
        var texto = new StringBuilder();
        try {
            RespostaDoModelo resposta =
                    modelo.responder(perfil, parametros.instrucoesSemBase(), comAssunto(assunto, pergunta), texto::append);
            if (ExplicacaoSemBase.podeSair(texto.toString(), assunto.map(a -> pergunta + "\n" + a).orElse(pergunta))) {
                aoReceberTrecho.accept(texto.toString());
                return new ResultadoDaConversa(
                        resposta.modelo(), parametros.versaoDoPrompt(), resposta.uso(), List.of(), recuperados, false, false, incompleta, assunto,
                        OrigemDaResposta.NAO_ENCONTRADA);
            }
        } catch (RuntimeException e) {
            // Sem a explicação, o texto fixo ainda responde. O erro já foi registrado por quem chamou o modelo.
        }
        aoReceberTrecho.accept(NAO_ENCONTREI);
        // O texto fixo não é de nenhum modelo: model vazio e uso zerado.
        return new ResultadoDaConversa(
                "", parametros.versaoDoPrompt(), new Uso(0, 0), List.of(), recuperados, true, false, incompleta, assunto, OrigemDaResposta.NAO_ENCONTRADA);
    }

    private TipoDaPergunta tipoDe(Perfil perfil, String pergunta) {
        try {
            return classificador.classificar(perfil, pergunta);
        } catch (RuntimeException e) {
            ModeloFalhouException.relancarSeForaDoAr(e);
            // O lado seguro: sem saber o tipo, o modelo não responde com conhecimento próprio.
            return TipoDaPergunta.EMPRESA;
        }
    }

    private Optional<String> assuntoQueFalta(Perfil perfil, List<Troca> anteriores, String pergunta) {
        if (anteriores.isEmpty()) {
            return Optional.empty();
        }
        try {
            return assuntoDaPergunta.queFalta(perfil, anteriores, pergunta);
        } catch (RuntimeException e) {
            ModeloFalhouException.relancarSeForaDoAr(e);
            // O assunto melhora a busca, mas não é condição para responder. O erro fica no span da chamada.
            return Optional.empty();
        }
    }

    /**
     * A conversa vem do cliente: vai toda na mensagem do usuário, nunca nas instruções. As trocas sobre a empresa
     * ficam de fora: repetida aqui, uma regra dela sairia sem fonte e com o aviso de que não é da empresa.
     */
    static String comConversa(List<Troca> conversa, String pergunta) {
        var texto = new StringBuilder();
        List<Troca> anteriores = conversa.stream().filter(t -> !t.sobreAEmpresa()).toList();
        if (!anteriores.isEmpty()) {
            texto.append("Conversa até aqui:\n");
            for (Troca t : anteriores) {
                texto.append("Usuário: ").append(t.pergunta().strip()).append('\n')
                        .append("Assistente: ").append(t.resposta().strip()).append('\n');
            }
            texto.append('\n');
        }
        return texto.append("Mensagem: ").append(pergunta).toString();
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
        return texto.append(comAssunto(assunto, pergunta)).toString();
    }

    private static String comAssunto(Optional<String> assunto, String pergunta) {
        return assunto.map(a -> "Assunto da conversa: " + a + "\n").orElse("") + "Pergunta: " + pergunta;
    }
}
