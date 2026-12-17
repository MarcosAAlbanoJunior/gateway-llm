package dev.gatewayllm.aicore.domain;

import java.text.Normalizer;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Confere a explicação em termos gerais dada quando os documentos não respondem a uma pergunta sobre a empresa
 * (ADR-0024). Não deixa sair número, data ou lei que o usuário não escreveu, também por extenso, porque veio da
 * memória do modelo; nem afirmação sobre a empresa ou nome próprio, a não ser na frase que manda confirmar com o RH;
 * nem texto em outro alfabeto, que o modelo às vezes mistura. Na dúvida, não deixa.
 */
public final class ExplicacaoSemBase {

    private static final Pattern MARCADOR_DE_LISTA = Pattern.compile("(?m)^\\s*\\d{1,2}[.)]\\s");
    private static final Pattern DADO = Pattern.compile("\\d+(?:[.,]\\d+)*"
            + "|\\b(?:dois|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|onze|doze|treze|catorze|quatorze|quinze|dezesseis"
            + "|dezessete|dezoito|dezenove|vinte|trinta|quarenta|cinquenta|sessenta|setenta|oitenta|noventa|cem|cento"
            + "|duzent[oa]s|trezent[oa]s|quinhent[oa]s|(?:quatro|seis|sete|oito|nove)cent[oa]s|mil|milhao|milhoes|bilhao|bilhoes)\\b"
            + "|\\bum[a]? (?:dia|semana|quinzena|mes|bimestre|trimestre|semestre|ano|hora|salario|parcela)\\b"
            + "|\\bdias? ut(?:il|eis)\\b|\\b(?:inicio|comeco|fim|final) do mes\\b"
            + "|\\b(?:metade|dobro|triplo|terco|tercos|quinto|sexto|setimo|oitavo|nono|decimo)\\b"
            + "|\\b(?:janeiro|fevereiro|marco|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro)\\b"
            + "|\\b(?:artigo|art\\.|lei|leis|clt|constituicao|decreto|sumula)(?![a-z])");

    private static final Pattern FIM_DE_FRASE = Pattern.compile("(?<=[.!?])\\s+|\\R");
    /** Frase que só manda procurar o RH. "O RH pode confirmar que a empresa oferece" já afirma. */
    private static final Pattern INDICA_O_RH = Pattern.compile("(?iu)^\\P{L}*(?:(?:mas|no entanto|porém|por isso|então),? )?"
            + "(?:o RH (?:não )?(?:pode|poderá|deve|consegue|confirma|sabe|informa)(?!\\p{L})(?!.*\\bconfirmar? que\\b)"
            + "|(?:fale|converse|confirme|consulte|procure|verifique|pergunte)\\b.*\\bRH\\b).*");
    private static final Pattern AFIRMA = Pattern.compile("(?iu)\\b(?:na|pela|nossa|nesta|desta) empresa\\b"
            + "|\\b(?:a|da|sua|esta) empresa (?:não |já |também )?(?:tem|oferece|paga|dá|concede|fornece|possui|permite|exige|cobre"
            + "|garante|disponibiliza|proíbe|aceita|define|segue|costuma|é|faz|ajuda|contribui|reembolsa)(?!\\p{L})"
            + "|(?<!\\p{L})você (?:não |já |também )?(?:pode|tem|deve|precisa|recebe|ganha)(?!\\p{L})"
            + "|\\baqui\\b|^\\P{L}*(?:sim|não),");
    private static final Pattern REGRA = Pattern.compile("(?iu)(?<!\\p{L})é (?:permitido|proibido|obrigatório)(?!\\p{L})");
    private static final Pattern EMPRESAS_EM_GERAL = Pattern.compile("(?iu)\\bempresas\\b");
    /** "Depende da política da empresa": diz que muda de uma para outra. Vale só até a próxima vírgula. */
    private static final Pattern SEM_CERTEZA = Pattern.compile(
            "(?iu)\\b(?:depend\\p{L}+|vari(?:a|am|ar|ando)|ou não)(?!\\p{L})[^,;]*");
    /** Palavra com maiúscula no meio da frase, ou duas seguidas em qualquer lugar; sigla não conta. */
    private static final Pattern NOME_PROPRIO = Pattern.compile("(?<=[\\p{L},;:] )\\p{Lu}\\p{Ll}+|\\p{Lu}\\p{Ll}+ \\p{Lu}\\p{Ll}+");
    /** "Murilo é analista": sem artigo antes, quem faz ou é algo no começo da frase costuma ser uma pessoa. */
    private static final Pattern PESSOA = Pattern.compile("^\\P{L}*(?!(?:Isso|Isto|Este|Esta|Esse|Essa|Ele|Ela|Não|Geralmente"
            + "|Normalmente|Também) )\\p{Lu}\\p{Ll}+ (?:(?:é|foi) (?!uma? )|(?:trabalha|atua|mora|cuida|ocupa|lidera|gerencia|chefia) )");
    private static final Pattern OUTRO_ALFABETO = Pattern.compile("[\\p{L}&&[^\\p{IsLatin}]]");

    private static final Pattern NAO_LETRA = Pattern.compile("\\P{L}+");

    private ExplicacaoSemBase() {}

    /** @param pergunta a pergunta e o assunto dela, como o usuário os escreveu */
    public static boolean podeSair(String resposta, String pergunta) {
        return !resposta.isBlank()
                && !OUTRO_ALFABETO.matcher(resposta).find()
                && FIM_DE_FRASE.splitAsStream(resposta)
                        .filter(f -> !INDICA_O_RH.matcher(f).matches()).noneMatch(f -> afirmaAlgo(f, pergunta))
                && dados(pergunta).containsAll(dados(MARCADOR_DE_LISTA.matcher(resposta).replaceAll("")));
    }

    private static boolean afirmaAlgo(String frase, String pergunta) {
        return AFIRMA.matcher(SEM_CERTEZA.matcher(frase).replaceAll("")).find()
                || REGRA.matcher(frase).find() && !EMPRESAS_EM_GERAL.matcher(frase).find()
                || PESSOA.matcher(frase).find()
                || NOME_PROPRIO.matcher(frase).find()
                || !Collections.disjoint(palavras(frase), nomes(pergunta));
    }

    /** Palavras com maiúscula, menos a que começa a pergunta. */
    private static Set<String> nomes(String pergunta) {
        return NOME_PROPRIO.matcher(pergunta).results().flatMap(n -> palavras(n.group()).stream())
                .filter(n -> !pergunta.startsWith(n)).collect(Collectors.toSet());
    }

    private static Set<String> palavras(String texto) {
        return NAO_LETRA.splitAsStream(texto).collect(Collectors.toSet());
    }

    private static Set<String> dados(String texto) {
        String simples = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        var achados = new HashSet<String>();
        DADO.matcher(simples).results().forEach(r -> achados.add(r.group()));
        return achados;
    }
}
