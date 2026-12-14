package dev.gatewayllm.aicore.domain;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Perfil do solicitante, vindo de exatamente um realm role do Keycloak (ADR-0010). Define a chave
 * do LiteLLM usada nas chamadas (ADR-0014).
 */
public enum Perfil {
    ANALISTA("analista"),
    GESTOR("gestor");

    private final String papel;

    Perfil(String papel) {
        this.papel = papel;
    }

    public String papel() {
        return papel;
    }

    /**
     * Resolve o perfil a partir dos realm roles do token. Papéis que não são de perfil são
     * ignorados. Sem nenhum papel de perfil, ou com mais de um, não há perfil.
     */
    public static Perfil dosPapeis(Collection<String> papeis) {
        List<Perfil> encontrados = Arrays.stream(values()).filter(p -> papeis.contains(p.papel)).toList();
        if (encontrados.size() != 1) {
            throw new PerfilInvalidoException(encontrados.size());
        }
        return encontrados.getFirst();
    }
}
