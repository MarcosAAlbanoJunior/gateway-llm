package dev.gatewayllm.aicore.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class PerfilTest {

    @Test
    void deveResolverAnalistaQuandoOUnicoPapelDePerfilEAnalista() {
        assertThat(Perfil.dosPapeis(Set.of("default-roles-gateway-llm", "analista"))).isEqualTo(Perfil.ANALISTA);
    }

    @Test
    void deveResolverGestorQuandoOUnicoPapelDePerfilEGestor() {
        assertThat(Perfil.dosPapeis(Set.of("gestor"))).isEqualTo(Perfil.GESTOR);
    }
}
