package dev.gatewayllm.aicore.adapter.out.litellm;

import com.openai.errors.OpenAIServiceException;
import java.io.InterruptedIOException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Falha numa chamada ao LiteLLM, só com o tipo do erro e o status HTTP. A exceção original não vai como
 * causa: há provedores que repetem o pedido na mensagem de erro, e o Tomcat a registraria no log (§6.1).
 */
final class LiteLlmFalhouException extends RuntimeException {

    private static final Logger LOG = LoggerFactory.getLogger(LiteLlmFalhouException.class);

    private LiteLlmFalhouException(String mensagem, StackTraceElement[] pilha) {
        super(mensagem);
        setStackTrace(pilha);
    }

    /** @param chamada qual das chamadas ao LiteLLM falhou, para o log */
    static LiteLlmFalhouException de(String chamada, Throwable original) {
        Throwable erro = original;
        // No timeout, o cliente fecha o socket, e a causa mais funda pareceria um problema de rede.
        while (!(erro instanceof OpenAIServiceException || erro instanceof InterruptedIOException) && erro.getCause() != null) {
            erro = erro.getCause();
        }
        String tipo = erro.getClass().getSimpleName();
        String descricao = switch (erro) {
            case OpenAIServiceException http -> tipo + ", HTTP " + http.statusCode();
            case InterruptedIOException timeout -> "tempo esgotado (" + tipo + ")";
            default -> tipo;
        };
        return new LiteLlmFalhouException(chamada + ": " + descricao, erro.getStackTrace());
    }

    /** Faz a chamada e troca qualquer erro por um sem conteúdo, que também vai ao log. */
    static <T> T traduzindo(String chamada, Supplier<T> pedido) {
        try {
            return pedido.get();
        } catch (RuntimeException e) {
            throw de(chamada, e).registrada();
        }
    }

    /** Registra na thread do pedido, onde o log leva o traceId; a linha do Tomcat sai sem ele. */
    LiteLlmFalhouException registrada() {
        LOG.warn("falha ao chamar o LiteLLM, {}", getMessage());
        return this;
    }
}
