---
id: ADR-0009
title: Repassar o access token ao ai-core e validá-lo lá como resource server
status: Aceito
date: 2026-12-14
summary: O ai-core não confia em header de identidade; valida o JWT do Keycloak (assinatura e aud=ai-core) e converte num Solicitante do domínio.
modules: [ai-core, bff]
---

# 0009. Repassar o access token ao ai-core e validá-lo lá como resource server

## Contexto
O ai-core decide o que cada usuário pode ler. Se ele confia num header `X-Profile` vindo do BFF,
qualquer processo que alcance a porta dele lê documentos de gestor.

## Decisão
O BFF repassa o access token no header `Authorization`. O ai-core é OAuth2 Resource Server (Spring
Security com o JWKS do Keycloak) e exige que `aud` contenha `ai-core`, o que um audience mapper no
Keycloak garante. Um adapter de entrada converte o JWT num `Solicitante` (sub e perfil); o domínio
não depende de Spring Security.

## Alternativas consideradas
- **Header de identidade confiável:** simples, mas confiança implícita na rede.
- **Header assinado pelo BFF:** criptografia própria para manter, sem ganho sobre o JWT.
- **Token exchange no Keycloak:** token dedicado ao ai-core, mas mais configuração que um audience
  mapper sem ganho real com um só serviço a jusante.

## Consequências
- O ai-core depende do Keycloak para obter as chaves públicas (cacheadas).
- Regras ArchUnit impedem Spring Security no pacote de domínio.

## Como validar
Testes do adapter: token sem assinatura válida, expirado ou sem `aud=ai-core` recebe 401.
