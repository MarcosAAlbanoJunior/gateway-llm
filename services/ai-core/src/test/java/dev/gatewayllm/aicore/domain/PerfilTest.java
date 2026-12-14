package dev.gatewayllm.aicore.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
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

    @Test
    void deveRecusarQuandoNaoHaPapelDePerfil() {
        assertThatThrownBy(() -> Perfil.dosPapeis(Set.of("default-roles-gateway-llm", "offline_access")))
                .isInstanceOf(PerfilInvalidoException.class);
    }

    @Test
    void deveRecusarQuandoNaoHaPapelNenhum() {
        assertThatThrownBy(() -> Perfil.dosPapeis(List.of())).isInstanceOf(PerfilInvalidoException.class);
    }

    @Test
    void deveRecusarQuandoHaDoisPapeisDePerfil() {
        assertThatThrownBy(() -> Perfil.dosPapeis(Set.of("analista", "gestor")))
                .isInstanceOf(PerfilInvalidoException.class);
    }

    @Test
    void deveIgnorarMaiusculasDiferentesComoPapelDesconhecido() {
        assertThatThrownBy(() -> Perfil.dosPapeis(Set.of("Gestor"))).isInstanceOf(PerfilInvalidoException.class);
    }

    @Test
    void analistaEnxergaPublicoEAnalistas() {
        assertThat(Perfil.ANALISTA.gruposDeAcesso())
                .containsExactlyInAnyOrder(GrupoDeAcesso.PUBLICO, GrupoDeAcesso.ANALISTAS);
    }

    @Test
    void gestorEnxergaPublicoAnalistasEGestores() {
        assertThat(Perfil.GESTOR.gruposDeAcesso())
                .containsExactlyInAnyOrder(GrupoDeAcesso.PUBLICO, GrupoDeAcesso.ANALISTAS, GrupoDeAcesso.GESTORES);
    }
}
