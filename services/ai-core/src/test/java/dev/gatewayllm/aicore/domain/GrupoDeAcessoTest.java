package dev.gatewayllm.aicore.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class GrupoDeAcessoTest {

    @Test
    void deveAcharOGrupoPeloNomeGravadoNosMetadados() {
        assertThat(GrupoDeAcesso.doNome("gestores")).contains(GrupoDeAcesso.GESTORES);
        assertThat(GrupoDeAcesso.doNome("publico")).contains(GrupoDeAcesso.PUBLICO);
    }

    @Test
    void naoDeveAcharNomeDesconhecidoNemONomeDaConstante() {
        assertThat(GrupoDeAcesso.doNome("diretoria")).isEqualTo(Optional.empty());
        assertThat(GrupoDeAcesso.doNome("GESTORES")).isEmpty();
        assertThat(GrupoDeAcesso.doNome(null)).isEmpty();
    }
}
