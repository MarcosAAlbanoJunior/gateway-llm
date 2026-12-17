package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Acha na resposta as citações às fontes, como {@code [2]}, enquanto ela passa (ADR-0025). Renumera as que existem
 * pela ordem em que aparecem, para bater com a lista que vai à tela, e tira do texto as que não existem. Segura só o
 * fim do que chegou, enquanto ele pode ser o começo de uma citação.
 */
final class FiltroDeCitacoes implements Consumer<String> {

    /** Até dois algarismos: {@code [2027]} é conteúdo. As repetições têm teto para o modelo em laço não estourar a pilha. */
    private static final Pattern CITACAO = Pattern.compile("(?iu)(\\s{0,2})\\[\\s?(?:(?:fontes?|trechos?)\\s)?"
            + "(\\d{1,2}(?:\\s?(?:,\\s?e|[,;ea–-])\\s?\\d{1,2}){0,9})\\s?]");
    /** O espaço também espera: se a citação depois dele não existir, ele sai junto. */
    private static final Pattern PODE_SER_CITACAO = Pattern.compile("(?:\\s{0,2}\\[[\\p{L}\\d\\s,;–-]*|\\s{1,2})$");
    private static final int MAXIMO_SEGURADO = 40;
    private static final Pattern NUMERO_OU_INTERVALO = Pattern.compile("(?iu)(\\d+)(?:\\s?[a–-]\\s?(\\d+))?");
    private static final Pattern PALAVRA = Pattern.compile("\\d+(?:[.,]\\d+){0,4}|[a-z]{4,}");

    private final Consumer<String> destino;
    private final List<Fonte> fontes;
    private final List<Fonte> citadas = new ArrayList<>();
    private final StringBuilder pendente = new StringBuilder();
    private final StringBuilder entregue = new StringBuilder();

    /** @param fontes as que o modelo recebeu, na ordem em que foram numeradas; ao menos uma */
    FiltroDeCitacoes(Consumer<String> destino, List<Fonte> fontes) {
        this.destino = destino;
        this.fontes = List.copyOf(fontes);
    }

    @Override
    public void accept(String trecho) {
        pendente.append(trecho);
        String texto = CITACAO.matcher(pendente).replaceAll(c -> Matcher.quoteReplacement(renumerada(c.group(1), c.group(2))));
        Matcher fim = PODE_SER_CITACAO.matcher(texto).region(Math.max(0, texto.length() - MAXIMO_SEGURADO), texto.length());
        int ate = fim.find() ? fim.start() : texto.length();
        pendente.setLength(0);
        pendente.append(texto, ate, texto.length());
        entregar(texto.substring(0, ate));
    }

    /**
     * Fim da resposta: entrega o que faltava e devolve as fontes citadas, na ordem dos números do texto. Sem
     * nenhuma, devolve a que tem mais palavras em comum com a resposta: a tela nunca fica sem fonte. Vazia só se não
     * sobrou texto, quando a resposta era só uma citação inexistente.
     */
    List<Fonte> citadas() {
        entregar(pendente.toString());
        pendente.setLength(0);
        if (entregue.toString().isBlank()) {
            return List.of();
        }
        return citadas.isEmpty() ? List.of(maisParecidaComAResposta()) : List.copyOf(citadas);
    }

    private void entregar(String texto) {
        if (!texto.isEmpty()) {
            entregue.append(texto);
            destino.accept(texto);
        }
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

    /** No empate, a de maior score, que vem antes. */
    private Fonte maisParecidaComAResposta() {
        Set<String> daResposta = palavras(entregue.toString());
        return fontes.stream()
                .sorted(Comparator.comparingLong((Fonte f) -> palavras(f.trecho()).stream().filter(daResposta::contains).count())
                        .reversed())
                .findFirst().orElseThrow();
    }

    private static Set<String> palavras(String texto) {
        String simples = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        return PALAVRA.matcher(simples).results().map(p -> p.group()).collect(Collectors.toSet());
    }
}
