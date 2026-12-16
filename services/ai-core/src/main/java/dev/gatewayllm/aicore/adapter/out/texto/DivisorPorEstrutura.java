package dev.gatewayllm.aicore.adapter.out.texto;

import dev.gatewayllm.aicore.application.DivisorDeTexto;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;

/**
 * Divide pela estrutura do documento: uma seção por pedaço, com o título dela no começo. Seção maior
 * que o teto de tokens é cortada entre parágrafos, depois entre linhas de lista ou tabela, entre frases
 * e, em último caso, entre palavras; cada pedaço repete o título, que diz do que o trecho trata.
 *
 * <p>O título vem marcado com {@code #} (ver {@link TextoComEstrutura}). Só quando o documento não
 * marca nenhum, como no PDF e no texto puro, ele é reconhecido pela forma: primeira linha de um bloco,
 * curta e sem pontuação no fim. Errar esse palpite só muda onde o texto é cortado, nunca o que é
 * guardado. A contagem usa o tokenizador padrão do Spring AI; para o modelo de embedding ela é
 * aproximada.
 */
public final class DivisorPorEstrutura implements DivisorDeTexto {

    private static final int MAIOR_TITULO = 80;
    /** Acima disto a linha não foi quebrada numa largura fixa, e não serve de medida. */
    private static final int MAIOR_LARGURA = 100;
    private static final Pattern TITULO_MARCADO = Pattern.compile("#{1,6}\\h+(.+)");
    private static final Pattern TITULO_PELA_FORMA =
            Pattern.compile("[\\p{Lu}\\d][^\\n\\t]{0," + (MAIOR_TITULO - 2) + "}[^\\s.,;:!?…]");
    private static final Pattern NUMERADO = Pattern.compile("\\d+[.)]\\h.*");
    private static final Pattern NUMERO_DE_PAGINA =
            Pattern.compile("(?:p[áa]g(?:ina|\\.)?\\h*)?\\d+(?:\\h*(?:de|/)\\h*\\d+)?",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern QUEBRA_DE_LINHA = Pattern.compile("\\r\\n|\\R");
    private static final Pattern LINHA_EM_BRANCO = Pattern.compile("\\n\\h*\\n\\s*");
    private static final Pattern FIM_DE_FRASE = Pattern.compile("(?<=[.!?…])\\s+");
    private static final Pattern ESPACO = Pattern.compile("\\s+");
    private static final JTokkitTokenCountEstimator CONTADOR = new JTokkitTokenCountEstimator();

    private final int teto;

    public DivisorPorEstrutura(int tokensPorPedaco) {
        this.teto = tokensPorPedaco;
    }

    private record Secao(String titulo, List<String> paragrafos) {}

    @Override
    public List<String> dividir(String texto) {
        return secoes(texto).stream().flatMap(this::pedacos).toList();
    }

    static int tokens(String texto) {
        return CONTADOR.estimate(texto);
    }

    private static List<Secao> secoes(String texto) {
        List<List<String>> blocos = LINHA_EM_BRANCO
                .splitAsStream(QUEBRA_DE_LINHA.matcher(texto.strip()).replaceAll("\n"))
                .filter(bloco -> !bloco.isBlank())
                .map(bloco -> bloco.strip().lines().toList())
                .toList();
        boolean marcados = blocos.stream().anyMatch(b -> TITULO_MARCADO.matcher(b.getFirst()).matches());
        int largura = blocos.stream().flatMap(List::stream).mapToInt(String::length).max().orElse(0);

        var secoes = new ArrayList<Secao>();
        var atual = new Secao("", new ArrayList<>());
        for (int i = 0; i < blocos.size(); i++) {
            List<String> linhas = blocos.get(i);
            String primeira = linhas.getFirst().strip();
            Matcher marcado = TITULO_MARCADO.matcher(primeira);
            String titulo;
            if (marcado.matches()) {
                titulo = marcado.group(1).strip();
            } else if (!marcados && pareceTitulo(blocos, i, largura)) {
                titulo = primeira;
            } else {
                atual.paragrafos().add(String.join("\n", linhas));
                continue;
            }
            if (atual.paragrafos().isEmpty()) {
                // Título seguido de título (o do documento e o da primeira seção): ficam juntos.
                titulo = atual.titulo().isEmpty() ? titulo : atual.titulo() + "\n" + titulo;
            } else {
                secoes.add(atual);
            }
            atual = new Secao(titulo, new ArrayList<>());
            if (linhas.size() > 1) {
                atual.paragrafos().add(String.join("\n", linhas.subList(1, linhas.size())).strip());
            }
        }
        secoes.add(atual);
        return secoes;
    }

    /** {@code largura} é a da linha mais longa do documento. */
    private static boolean pareceTitulo(List<List<String>> blocos, int i, int largura) {
        List<String> linhas = blocos.get(i);
        String primeira = linhas.getFirst().strip();
        if (!TITULO_PELA_FORMA.matcher(primeira).matches() || NUMERO_DE_PAGINA.matcher(primeira).matches()) {
            return false;
        }
        if (NUMERADO.matcher(primeira).matches()) {
            // Vizinho também numerado: são os passos de uma lista, não o título de uma seção.
            String anterior = i == 0 ? "" : blocos.get(i - 1).getLast();
            String seguinte = linhas.size() > 1 ? linhas.get(1) : i + 1 < blocos.size() ? blocos.get(i + 1).getFirst() : "";
            if (NUMERADO.matcher(anterior.strip()).matches() || NUMERADO.matcher(seguinte.strip()).matches()) {
                return false;
            }
        }
        // Linha que quase enche a largura, ou que segue em minúscula, é um parágrafo quebrado em linhas.
        return linhas.size() == 1
                || !continua(linhas.get(1)) && primeira.length() <= 0.6 * Math.min(largura, MAIOR_LARGURA);
    }

    private static boolean continua(String linha) {
        return !linha.isBlank() && Character.isLowerCase(linha.strip().codePointAt(0));
    }

    private Stream<String> pedacos(Secao secao) {
        if (secao.paragrafos().isEmpty()) {
            return agrupar(List.of(secao.titulo()), "", teto).stream().filter(p -> !p.isBlank());
        }
        // O título repetido não pode tomar o lugar do texto: grande demais, ele vira um parágrafo.
        if (tokens(secao.titulo()) > teto / 4) {
            var paragrafos = new ArrayList<String>(List.of(secao.titulo()));
            paragrafos.addAll(secao.paragrafos());
            return agrupar(paragrafos, "", teto).stream();
        }
        return agrupar(secao.paragrafos(), secao.titulo().isEmpty() ? "" : secao.titulo() + "\n", teto).stream();
    }

    /** Corta entre parágrafos; o que não cabe, entre linhas, frases, palavras e, por fim, no meio delas. */
    private static List<String> agrupar(List<String> paragrafos, String prefixo, int teto) {
        return juntar(paragrafos, "\n\n", prefixo, teto, paragrafo ->
                juntar(linhas(paragrafo), "\n", prefixo, teto, linha ->
                        juntar(List.of(FIM_DE_FRASE.split(linha)), " ", prefixo, teto, frase ->
                                juntar(List.of(ESPACO.split(frase)), " ", prefixo, teto, palavra ->
                                        partir(palavra, prefixo, teto)))));
    }

    /** As linhas de uma lista ou tabela; prosa quebrada numa largura fixa volta inteira. */
    private static List<String> linhas(String paragrafo) {
        List<String> linhas = paragrafo.lines().toList();
        boolean prosa = linhas.stream().skip(1).anyMatch(l -> continua(l) && l.indexOf('\t') < 0);
        return prosa ? List.of(paragrafo) : linhas;
    }

    /** Junta partes vizinhas enquanto couberem no teto; a que não cabe sozinha é quebrada mais fino. */
    private static List<String> juntar(
            List<String> partes, String separador, String prefixo, int teto, Function<String, List<String>> quebrar) {
        var pedacos = new ArrayList<String>();
        String atual = null;
        for (String parte : partes) {
            String junto = atual == null ? prefixo + parte : atual + separador + parte;
            if (tokens(junto) <= teto) {
                atual = junto;
                continue;
            }
            if (atual != null) {
                pedacos.add(atual);
            }
            atual = prefixo + parte;
            if (tokens(atual) > teto) {
                pedacos.addAll(quebrar.apply(parte));
                atual = null;
            }
        }
        if (atual != null) {
            pedacos.add(atual);
        }
        return pedacos;
    }

    /** Texto sem espaços maior que o teto (uma chave, um base64): corta ao meio até caber. */
    private static List<String> partir(String palavra, String prefixo, int teto) {
        if (palavra.length() < 2 || tokens(prefixo + palavra) <= teto) {
            return List.of(prefixo + palavra);
        }
        int meio = palavra.offsetByCodePoints(0, palavra.codePointCount(0, palavra.length()) / 2);
        return Stream.of(palavra.substring(0, meio), palavra.substring(meio))
                .filter(p -> !p.isEmpty())
                .flatMap(p -> partir(p, prefixo, teto).stream())
                .toList();
    }
}
