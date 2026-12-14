package dev.gatewayllm.aicore.adapter.in.web;

import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.security.oauth2.jwt.Jwt;

/** Converte o JWT já validado num {@link Solicitante} do domínio (ADR-0009). */
final class SolicitanteDoJwt {

    private SolicitanteDoJwt() {}

    static Solicitante converter(Jwt jwt) {
        return new Solicitante(jwt.getSubject(), Perfil.dosPapeis(papeisDoRealm(jwt)));
    }

    private static Collection<String> papeisDoRealm(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !(realmAccess.get("roles") instanceof Collection<?> papeis)) {
            return List.of();
        }
        return papeis.stream().map(String::valueOf).toList();
    }
}
