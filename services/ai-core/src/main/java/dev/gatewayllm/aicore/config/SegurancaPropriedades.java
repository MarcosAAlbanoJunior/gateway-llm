package dev.gatewayllm.aicore.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Validação do JWT (ADR-0009). O emissor é o que vai no {@code iss} do token; o JWKS pode ter
 * outro host, para o ai-core alcançar o Keycloak por dentro da rede do compose.
 */
@ConfigurationProperties("gateway.seguranca")
public record SegurancaPropriedades(String emissor, String jwkSetUri, String audiencia) {}
