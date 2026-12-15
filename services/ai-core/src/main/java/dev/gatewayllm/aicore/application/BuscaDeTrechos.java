package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import java.util.List;
import java.util.Set;

/**
 * Porta de saída da busca por similaridade. Os grupos são obrigatórios e o filtro vai na própria
 * query (ADR-0005); o perfil escolhe a chave do LiteLLM do embedding da pergunta (ADR-0014). Devolve
 * até {@code topK} trechos, do mais parecido ao menos parecido.
 */
public interface BuscaDeTrechos {

    List<Fonte> buscar(Perfil perfil, String pergunta, Set<GrupoDeAcesso> grupos, int topK);
}
