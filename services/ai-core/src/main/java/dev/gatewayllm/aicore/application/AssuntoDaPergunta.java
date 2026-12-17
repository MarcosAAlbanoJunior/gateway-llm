package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Perfil;
import java.util.List;
import java.util.Optional;

/**
 * Porta de saída que diz qual assunto da conversa falta numa pergunta de continuação ("e qual o valor
 * dele?"). Vazio quando a pergunta já se entende sozinha ou muda de assunto (ADR-0020).
 */
public interface AssuntoDaPergunta {

    /** @param anteriores trocas da conversa, da mais antiga à mais recente; nunca vazia */
    Optional<String> queFalta(Perfil perfil, List<Troca> anteriores, String pergunta);
}
