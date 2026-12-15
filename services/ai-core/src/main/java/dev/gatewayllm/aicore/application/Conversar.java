package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.MascaradorDePii;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Caso de uso do chat simples da Fase 1: pergunta direto ao modelo, sem RAG. */
public final class Conversar {

    /** Prompt de sistema da Fase 1; a versão dele é {@link #VERSAO_DO_PROMPT}. */
    public static final String INSTRUCOES =
            "Você é um assistente interno. Responda em português, de forma direta e curta.";

    public static final String VERSAO_DO_PROMPT = "chat-v1";

    private final ModeloDeChat modelo;

    public Conversar(ModeloDeChat modelo) {
        this.modelo = Objects.requireNonNull(modelo);
    }

    public ResultadoDaConversa executar(Solicitante solicitante, String pergunta, Consumer<String> aoReceberTrecho) {
        // Só a pergunta mascarada segue adiante (ADR-0015).
        String mascarada = MascaradorDePii.mascarar(pergunta);
        RespostaDoModelo resposta = modelo.responder(solicitante.perfil(), INSTRUCOES, mascarada, aoReceberTrecho);
        return new ResultadoDaConversa(resposta.modelo(), VERSAO_DO_PROMPT, resposta.uso(), List.of(), false, false);
    }
}
