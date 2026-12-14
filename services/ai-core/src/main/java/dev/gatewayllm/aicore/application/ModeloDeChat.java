package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Perfil;
import java.util.function.Consumer;

/**
 * Porta de saída para o modelo de chat. O adapter escolhe a chave do LiteLLM pelo perfil
 * (ADR-0014) e entrega os trechos da resposta conforme chegam, bloqueando até o fim. Devolve o
 * modelo e o uso de tokens informados no fim do stream.
 */
public interface ModeloDeChat {

    RespostaDoModelo responder(Perfil perfil, String instrucoes, String pergunta, Consumer<String> aoReceberTrecho);
}
