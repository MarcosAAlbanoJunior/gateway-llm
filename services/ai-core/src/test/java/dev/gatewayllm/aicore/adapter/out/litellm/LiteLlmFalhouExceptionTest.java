package dev.gatewayllm.aicore.adapter.out.litellm;

import static org.assertj.core.api.Assertions.assertThat;

import com.openai.errors.OpenAIIoException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/** O erro com status HTTP é coberto pelo {@code TraceUnicoTest}. */
class LiteLlmFalhouExceptionTest {

    /** No timeout, o cliente HTTP fecha o socket, e a causa mais funda parece um problema de rede. */
    @Test
    void deveDizerQueOTempoEsgotouNoTimeout() {
        var timeout = new InterruptedIOException("timeout");
        timeout.initCause(new SocketException("Socket closed"));

        var falha = LiteLlmFalhouException.de("chat", new CompletionException(new OpenAIIoException("segredo", timeout)));

        assertThat(falha).hasMessage("chat: tempo esgotado (InterruptedIOException)").hasNoCause();
    }

    @Test
    void deveDizerOTipoDaCausaQuandoNaoHaResposta() {
        var falha = LiteLlmFalhouException.de("chat", new OpenAIIoException("segredo", new ConnectException("segredo")));

        assertThat(falha).hasMessage("chat: ConnectException").hasNoCause();
    }
}
