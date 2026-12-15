package dev.gatewayllm.aicore.adapter.in.web;

import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /me}: o perfil do solicitante e os grupos que ele enxerga, pela regra do domínio
 * (ADR-0010). O web lê daqui, pelo BFF, os grupos do seletor de upload, sem repetir a regra.
 */
@RestController
class MeController {

    record Resposta(String profile, List<String> groups) {}

    @GetMapping("/me")
    Resposta me(@AuthenticationPrincipal Jwt jwt) {
        Solicitante solicitante = SolicitanteDoJwt.converter(jwt);
        // gruposDeAcesso itera na ordem do enum: publico, analistas, gestores.
        List<String> grupos = solicitante.perfil().gruposDeAcesso().stream().map(GrupoDeAcesso::nome).toList();
        return new Resposta(solicitante.perfil().papel(), grupos);
    }
}
