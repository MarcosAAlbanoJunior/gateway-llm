package dev.gatewayllm.aicore.application;

import java.util.Objects;

/**
 * Uma pergunta anterior do usuário e a resposta que ele recebeu, como o cliente as mandou.
 *
 * @param sobreAEmpresa a resposta veio dos documentos ou foi "não encontrei"; na dúvida, é verdadeiro
 */
public record Troca(String pergunta, String resposta, boolean sobreAEmpresa) {

    public Troca(String pergunta, String resposta) {
        this(pergunta, resposta, true);
    }

    public Troca {
        Objects.requireNonNull(pergunta, "pergunta");
        Objects.requireNonNull(resposta, "resposta");
    }
}
