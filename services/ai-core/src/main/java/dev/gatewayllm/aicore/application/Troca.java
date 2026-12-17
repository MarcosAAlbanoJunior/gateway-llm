package dev.gatewayllm.aicore.application;

import java.util.Objects;

/** Uma pergunta anterior do usuário e a resposta que ele recebeu, como o cliente as mandou. */
public record Troca(String pergunta, String resposta) {

    public Troca {
        Objects.requireNonNull(pergunta, "pergunta");
        Objects.requireNonNull(resposta, "resposta");
    }
}
