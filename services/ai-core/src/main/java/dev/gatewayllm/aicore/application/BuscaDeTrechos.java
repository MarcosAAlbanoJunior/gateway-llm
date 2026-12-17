package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Perfil;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Porta de saída da busca por similaridade. Os grupos são obrigatórios e o filtro vai na própria
 * query (ADR-0005); o perfil escolhe a chave do LiteLLM do embedding da pergunta (ADR-0014). Devolve
 * até {@code limite} trechos, do mais parecido ao menos parecido. Com {@code documento}, só os dele; os grupos
 * continuam valendo, porque saber o id não dá acesso.
 */
public interface BuscaDeTrechos {

    List<Fonte> buscar(Perfil perfil, String pergunta, Set<GrupoDeAcesso> grupos, Optional<String> documento, int limite);
}
