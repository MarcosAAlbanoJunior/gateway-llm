package dev.gatewayllm.aicore.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Troca CPF, e-mail e telefone por marcadores numerados ({@code [CPF_1]}, {@code [EMAIL_1]},
 * {@code [TELEFONE_1]}) com regex determinística (ADR-0015). A numeração vale por texto, em ordem de
 * aparição por tipo, e o mesmo valor recebe sempre o mesmo marcador, ainda que escrito de outro jeito
 * (com ou sem pontuação, maiúsculas no e-mail).
 *
 * <p>Com DDD, o número pode vir separado por hífen ou espaço ({@code 98765-4321}, {@code 3456 7890}) ou,
 * se for celular, sem separador ({@code 987654321}). Telefone sem DDD só é reconhecido como celular com
 * hífen ({@code 98765-4321}), para não confundir intervalos como {@code 2025-2026}. Onze dígitos soltos
 * são CPF se o dígito verificador conferir e celular se tiverem DDD e começarem por 9; senão ficam como
 * estão.
 */
public final class MascaradorDePii {

    private static final String EMAIL = "(?<email>[\\w.%+-]+@[\\w-]+(?:\\.[\\w-]+)+)";
    private static final String CPF = "(?<cpf>\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2})";
    private static final String TELEFONE = "(?<telefone>"
            + "(?:\\+55[\\s-]?)?(?:\\(\\d{2}\\)\\s?|\\d{2}[\\s-])(?:\\d{4,5}[\\s-]\\d{4}|9\\d{8})"
            + "|9\\d{4}-\\d{4}"
            + "|\\+55\\d{10,11})";
    private static final String ONZE_DIGITOS = "(?<onze>\\d{11})";

    /** Nada colado antes (letra, dígito, ponto, barra, hífen, +) e nada que continue o número depois. */
    private static final Pattern PII = Pattern.compile(
            "(?<![\\w.+/-])(?:" + EMAIL + "|" + CPF + "|" + TELEFONE + "|" + ONZE_DIGITOS + ")(?![\\w/-]|[.,]\\d)",
            Pattern.UNICODE_CHARACTER_CLASS);

    private MascaradorDePii() {}

    public static String mascarar(String texto) {
        return mascarar(texto, new HashMap<>());
    }

    /** Mascara textos que serão lidos juntos: a numeração é uma só, na ordem da lista. */
    public static List<String> mascararJuntos(List<String> textos) {
        Map<String, Map<String, Integer>> marcadores = new HashMap<>();
        return textos.stream().map(texto -> mascarar(texto, marcadores)).toList();
    }

    private static String mascarar(String texto, Map<String, Map<String, Integer>> marcadores) {
        Matcher m = PII.matcher(texto);
        StringBuilder saida = new StringBuilder();
        while (m.find()) {
            String tipo;
            String chave;
            if (m.group("email") != null) {
                tipo = "EMAIL";
                chave = m.group("email").toLowerCase(Locale.ROOT);
            } else if (m.group("cpf") != null) {
                tipo = "CPF";
                chave = soDigitos(m.group("cpf"));
            } else if (m.group("telefone") != null) {
                tipo = "TELEFONE";
                chave = semDdi(soDigitos(m.group("telefone")));
            } else {
                chave = m.group("onze");
                if (cpfValido(chave)) {
                    tipo = "CPF";
                } else if (celularComDdd(chave)) {
                    tipo = "TELEFONE";
                } else {
                    continue;
                }
            }
            Map<String, Integer> doTipo = marcadores.computeIfAbsent(tipo, t -> new HashMap<>());
            int numero = doTipo.computeIfAbsent(chave, c -> doTipo.size() + 1);
            m.appendReplacement(saida, Matcher.quoteReplacement("[" + tipo + "_" + numero + "]"));
        }
        m.appendTail(saida);
        return saida.toString();
    }

    private static String soDigitos(String s) {
        return s.replaceAll("\\D", "");
    }

    private static String semDdi(String digitos) {
        return digitos.length() > 11 && digitos.startsWith("55") ? digitos.substring(2) : digitos;
    }

    private static boolean celularComDdd(String onze) {
        return onze.charAt(0) != '0' && onze.charAt(1) != '0' && onze.charAt(2) == '9';
    }

    static boolean cpfValido(String onze) {
        if (onze.chars().distinct().count() == 1) {
            return false;
        }
        return digitoVerificador(onze, 9) == onze.charAt(9) - '0' && digitoVerificador(onze, 10) == onze.charAt(10) - '0';
    }

    private static int digitoVerificador(String cpf, int tamanho) {
        int soma = 0;
        for (int i = 0; i < tamanho; i++) {
            soma += (cpf.charAt(i) - '0') * (tamanho + 1 - i);
        }
        int resto = soma % 11;
        return resto < 2 ? 0 : 11 - resto;
    }
}
