package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Acha na resposta as citações às fontes, como {@code [2]}, enquanto ela passa (ADR-0025). Renumera as que existem
 * pela ordem em que aparecem, para bater com a lista que vai à tela, e tira do texto as que não existem. Segura só o
 * fim do que chegou, enquanto ele pode ser o começo de uma citação.
 */
final class FiltroDeCitacoes implements Consumer<String> {

    /**
     * {@code [1]}, {@code [1, 2]}, {@code [1-3]}, {@code [fonte 2]} e {@code [1] a [3]}. Até dois algarismos: {@code [2027]} é
     * conteúdo. {@code [trecho 3]} também fica: é o número do trecho no documento, que a tela mostra. As repetições têm
     * teto para o modelo em laço não estourar a pilha.
     */
    private static final Pattern CITACAO = Pattern.compile("(?iu)(\\s{0,2})(?:\\[(\\d{1,2})]\\s?(?:a|até|[–-])\\s?\\[(\\d{1,2})]"
            + "|\\[\\s?(?:fontes?\\s)?(\\d{1,2}(?:\\s?(?:,\\s?e|[,;ea–-])\\s?\\d{1,2}){0,19})\\s?])");
    /** O espaço também espera: se a citação depois dele não existir, ele sai junto. */
    private static final Pattern PODE_SER_CITACAO = Pattern.compile("(?iu)(?:\\s{0,2}\\[\\d{1,2}]\\s?(?:(?:a|at|até|[–-])\\s?)?(?:\\[\\d{0,2})?"
            + "|\\s{0,2}\\[[\\p{L}\\d\\s,;–-]*|\\s{1,2})$");
    private static final int MAXIMO_SEGURADO = 100;
    private static final Pattern NUMERO_OU_INTERVALO = Pattern.compile("(?iu)(\\d+)(?:\\s?[a–-]\\s?(\\d+))?");
    private static final Pattern FIM_DE_FRASE = Pattern.compile("(?:(?<=[.;!?])\\s|\\R)(?!\\s?\\[\\d)");
    /** "Para mais detalhes, fale com o RH" não vem de trecho nenhum: exige também metade das palavras da frase. */
    private static final int MINIMO_EM_COMUM = 2;
    private static final Pattern PALAVRA = Pattern.compile("\\d+(?:[.,]\\d+){0,4}|[a-z]{4,}");

    private final Consumer<String> destino;
    private final List<Fonte> fontes;
    private final boolean ampla;
    private final List<Fonte> citadas = new ArrayList<>();
    private final StringBuilder pendente = new StringBuilder();
    private final StringBuilder entregue = new StringBuilder();

    /**
     * @param fontes as que o modelo recebeu, na ordem em que foram numeradas; ao menos uma
     * @param ampla a pergunta pede vários itens: o modelo costuma citar um trecho só no fim da lista inteira
     */
    FiltroDeCitacoes(Consumer<String> destino, List<Fonte> fontes, boolean ampla) {
        this.ampla = ampla;
        this.destino = destino;
        this.fontes = List.copyOf(fontes);
    }

    @Override
    public void accept(String trecho) {
        pendente.append(trecho);
        Matcher fim = PODE_SER_CITACAO.matcher(pendente)
                .region(Math.max(0, pendente.length() - MAXIMO_SEGURADO), pendente.length());
        int ate = fim.find() ? fim.start() : pendente.length();
        String pronto = pendente.substring(0, ate);
        pendente.delete(0, ate);
        entregar(renumerado(pronto));
    }

    /**
     * Fim da resposta: entrega o que faltava e devolve as fontes citadas, na ordem dos números do texto. Sem
     * nenhuma, ou na pergunta ampla, a frase ou o item sem citação ganha a fonte com mais palavras em comum: a tela
     * nunca fica sem fonte. Vazia só se não sobrou texto, quando a resposta era só uma citação inexistente.
     */
    List<Fonte> citadas() {
        entregar(renumerado(pendente.toString()));
        pendente.setLength(0);
        if (entregue.toString().isBlank()) {
            return List.of();
        }
        if (citadas.isEmpty() || ampla) {
            dasFrasesSemCitacao().forEach(this::numeroNaTela);
        }
        if (citadas.isEmpty()) {
            maisParecida(palavras(entregue.toString())).ifPresent(this::numeroNaTela);
        }
        return List.copyOf(citadas);
    }

    private void entregar(String texto) {
        if (!texto.isEmpty()) {
            entregue.append(texto);
            destino.accept(texto);
        }
    }

    private String renumerado(String texto) {
        return CITACAO.matcher(texto).replaceAll(c -> Matcher.quoteReplacement(
                renumerada(c.group(1), c.group(4) == null ? c.group(2) + "-" + c.group(3) : c.group(4))));
    }

    private String renumerada(String espaco, String numeros) {
        String novos = NUMERO_OU_INTERVALO.matcher(numeros).results()
                .flatMapToInt(n -> {
                    int primeiro = Integer.parseInt(n.group(1));
                    return IntStream.rangeClosed(primeiro, n.group(2) == null ? primeiro : Integer.parseInt(n.group(2)));
                })
                .filter(n -> n >= 1 && n <= fontes.size())
                .mapToObj(n -> "[" + numeroNaTela(fontes.get(n - 1)) + "]")
                .distinct()
                .collect(Collectors.joining());
        return novos.isEmpty() ? "" : espaco + novos;
    }

    private int numeroNaTela(Fonte fonte) {
        if (!citadas.contains(fonte)) {
            citadas.add(fonte);
        }
        return citadas.indexOf(fonte) + 1;
    }

    /** A fonte de cada frase ou item que não tem citação própria e casa bem com um trecho. */
    private Stream<Fonte> dasFrasesSemCitacao() {
        return FIM_DE_FRASE.splitAsStream(entregue)
                .filter(frase -> !frase.stripTrailing().endsWith(":") && !CITACAO.matcher(frase).find())
                .map(FiltroDeCitacoes::palavras)
                .flatMap(frase -> maisParecida(frase).filter(f -> casaBem(f, frase)).stream());
    }

    private static boolean casaBem(Fonte fonte, Set<String> frase) {
        long emComum = emComum(fonte.trecho(), frase);
        return emComum >= MINIMO_EM_COMUM && 2 * emComum >= frase.size() || emComum > 0 && emComum == frase.size();
    }

    /** As palavras do título da seção, a primeira linha do trecho (ADR-0017), contam em dobro. No empate, o que veio antes. */
    private Optional<Fonte> maisParecida(Set<String> texto) {
        return fontes.stream()
                .sorted(Comparator.comparingLong((Fonte f) ->
                        emComum(f.trecho(), texto) + emComum(f.trecho().lines().findFirst().orElse(""), texto)).reversed())
                .findFirst();
    }

    private static long emComum(String trecho, Set<String> texto) {
        return palavras(trecho).stream().filter(texto::contains).count();
    }

    private static Set<String> palavras(String texto) {
        String simples = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        return PALAVRA.matcher(simples).results().map(p -> p.group()).collect(Collectors.toSet());
    }
}
