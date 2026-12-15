package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.util.List;

/**
 * Porta de saída para os trechos no pgvector (ADR-0004). Ao gravar, o adapter gera os embeddings
 * com a chave {@code ingestao} do LiteLLM (ADR-0014).
 */
public interface RepositorioDeTrechos {

    void gravar(List<TrechoDeDocumento> trechos);
}
