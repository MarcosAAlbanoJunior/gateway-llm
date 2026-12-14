---
id: ADR-0008
title: Autenticar com Keycloak via OIDC no BFF, com sessão em cookie
status: Aceito
date: 2026-12-14
summary: O BFF é cliente confidential do Keycloak (Authorization Code + PKCE); tokens ficam no servidor e o browser só tem cookie httpOnly.
modules: [bff, web]
---

# 0008. Autenticar com Keycloak via OIDC no BFF, com sessão em cookie

## Contexto
A primeira versão da spec usava usuários simulados no BFF. O controle de acesso aos documentos é a
garantia central do sistema, e com usuário simulado qualquer um escolhe o perfil. Tokens guardados
no browser ficam expostos a XSS.

## Decisão
Keycloak no Docker Compose, com o realm importado de um JSON versionado e dois usuários de teste
(analista e gestor). O BFF é cliente confidential e faz Authorization Code com PKCE. Os tokens ficam
na sessão do servidor, e o browser recebe só um cookie `httpOnly; Secure; SameSite=Lax`. O React não
toca em token.

## Alternativas consideradas
- **React como cliente público (PKCE no browser):** sem estado no BFF, mas token exposto no browser;
  as recomendações de OAuth para apps de navegador preferem o padrão BFF.
- **Manter usuários simulados:** mais simples, mas não demonstra controle de acesso real.

## Consequências
- Mais um serviço no compose e um realm para manter.
- O BFF passa a ter estado de sessão e cuida de renovar o token.

## Como validar
Teste de ponta a ponta: requisição sem sessão recebe 401 no BFF; login com cada usuário de teste
chega ao chat.
