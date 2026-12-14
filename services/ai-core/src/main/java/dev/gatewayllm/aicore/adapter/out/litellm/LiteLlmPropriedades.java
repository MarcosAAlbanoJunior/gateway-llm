package dev.gatewayllm.aicore.adapter.out.litellm;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Como chegar ao LiteLLM (ADR-0003). Só as chaves virtuais de perfil, nunca a master key (ADR-0014).
 *
 * @param baseUrl URL do LiteLLM, sem {@code /v1}
 * @param modelo nome do modelo de chat no {@code config.yaml} do LiteLLM
 */
@ConfigurationProperties("gateway.litellm")
public record LiteLlmPropriedades(String baseUrl, String modelo, String chaveAnalista, String chaveGestor) {}
