package dev.gatewayllm.aicore.adapter.in.web;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;

/**
 * Regras do token aceito pelo ai-core (ADR-0009): validade, emissor do realm e {@code aud}
 * contendo {@code ai-core}. A assinatura é conferida pelo decoder, com o JWKS do Keycloak.
 */
public final class ValidadorDeJwt {

    private ValidadorDeJwt() {}

    public static OAuth2TokenValidator<Jwt> para(String emissor, String audiencia) {
        OAuth2TokenValidator<Jwt> comAudiencia = new JwtClaimValidator<java.util.List<String>>(
                "aud", aud -> aud != null && aud.contains(audiencia));
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(emissor), comAudiencia);
    }
}
