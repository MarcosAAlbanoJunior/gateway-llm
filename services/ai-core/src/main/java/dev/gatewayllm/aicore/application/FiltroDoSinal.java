package dev.gatewayllm.aicore.application;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Separa a resposta tirada dos documentos da recusa do modelo (ADR-0024): o {@code SEM_RESPOSTA} pedido a ele, ou um
 * "o contexto não trata disso". Segura o começo enquanto ele pode ser uma recusa; se for, nada é entregue. Se não
 * for, entrega o que segurou e passa o resto conforme chega.
 */
final class FiltroDoSinal implements Consumer<String> {

    private static final String SINAL = "sem_resposta";
    private static final List<String> COMECOS_DE_RECUSA =
            List.of(SINAL, "nao ", "nao,", "o contexto", "o documento", "os documentos", "infelizmente", "desculp",
                    "sinto muito", "lament");
    private static final Pattern ANTES_DA_PRIMEIRA_LETRA = Pattern.compile("^[^\\p{L}]+");
    /** Sobre o texto sem acentos e em minúsculas. "Não há carência" nega, mas responde. */
    private static final Pattern RECUSA = Pattern.compile("\\b" + SINAL + "\\b"
            + "|\\bnao (?:sei|sabe|sabemos|encontrei)\\b"
            + "|\\bnao (?:ha|existem?|tenho|temos|contem|traz|constam?) (?:[a-z]+ ){0,2}(?:informac|menc|detalhes|dados)"
            + "|\\bnao (?:e|esta|foi|sao|estao|foram) (?:[a-z]+ )?(?:mencionad|especificad|informad)"
            + "|\\bnao e possivel (?:responder|saber|determinar|confirmar|afirmar)"
            + "|\\b(?:contexto|documentos?|trechos?|manual)\\b[^.]{0,40}\\bnao (?:[a-z]+ ){0,2}"
            + "(?:mencion|inform|especific|trata|fala|cont[eh]|diz|traz|respond|fornece)");

    private final Consumer<String> destino;
    private final boolean segurarTudo;
    private final StringBuilder comeco = new StringBuilder();
    private boolean liberado;

    /** @param segurarTudo só entrega no fim, quando a recusa pode vir em qualquer ponto da resposta */
    FiltroDoSinal(Consumer<String> destino, boolean segurarTudo) {
        this.destino = destino;
        this.segurarTudo = segurarTudo;
    }

    @Override
    public void accept(String trecho) {
        if (liberado) {
            destino.accept(trecho);
            return;
        }
        comeco.append(trecho);
        if (!segurarTudo && !podeSerRecusa()) {
            liberar();
        }
    }

    /** Fim da resposta. Falso se era uma recusa, ou vazia; nesse caso, nada foi entregue. */
    boolean respondeu() {
        if (!liberado) {
            if (comeco.toString().isBlank() || RECUSA.matcher(simples()).find()) {
                return false;
            }
            liberar();
        }
        return true;
    }

    private boolean podeSerRecusa() {
        String texto = ANTES_DA_PRIMEIRA_LETRA.matcher(simples()).replaceFirst("");
        return COMECOS_DE_RECUSA.stream().anyMatch(c -> c.startsWith(texto) || texto.startsWith(c));
    }

    private String simples() {
        return Normalizer.normalize(comeco, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private void liberar() {
        liberado = true;
        destino.accept(comeco.toString());
    }
}
