package dev.gatewayllm.aicore.adapter.out.litellm;

import com.openai.errors.OpenAIInvalidDataException;
import com.openai.errors.OpenAIServiceException;
import dev.gatewayllm.aicore.application.ModeloFalhouException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Falha numa chamada ao LiteLLM, só com o tipo do erro e o status HTTP. A exceção original não vai como
 * causa: há provedores que repetem o pedido na mensagem de erro, e o Tomcat a registraria no log (§6.1).
 */
final class LiteLlmFalhouException extends ModeloFalhouException {

    private static final Logger LOG = LoggerFactory.getLogger(LiteLlmFalhouException.class);

    private LiteLlmFalhouException(String mensagem, boolean foraDoAr, StackTraceElement[] pilha) {
        super(mensagem, foraDoAr);
        setStackTrace(pilha);
    }

    /** @param chamada qual das chamadas ao LiteLLM falhou, para o log */
    static LiteLlmFalhouException de(String chamada, Throwable original) {
        Throwable erro = original;
        // No timeout, o cliente fecha o socket, e a causa mais funda pareceria um problema de rede.
        // Resposta ilegível também para aqui: a causa dela, do Jackson, é uma IOException, e pareceria falta de conexão.
        while (!(erro instanceof OpenAIServiceException || erro instanceof OpenAIInvalidDataException
                        || erro instanceof InterruptedIOException || erro instanceof TimeoutException) && erro.getCause() != null) {
            erro = erro.getCause();
        }
        String tipo = erro.getClass().getSimpleName();
        String descricao = switch (erro) {
            case OpenAIServiceException http -> tipo + ", HTTP " + http.statusCode();
            case InterruptedIOException _, TimeoutException _ -> "tempo esgotado (" + tipo + ")";
            default -> tipo;
        };
        // Com o Ollama parado, o LiteLLM responde 500. Tempo esgotado não conta: o modelo pode estar carregando.
        boolean foraDoAr = switch (erro) {
            case OpenAIServiceException http -> http.statusCode() >= 500;
            case InterruptedIOException _ -> false;
            default -> erro instanceof IOException;
        };
        return new LiteLlmFalhouException(chamada + ": " + descricao, foraDoAr, erro.getStackTrace());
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
