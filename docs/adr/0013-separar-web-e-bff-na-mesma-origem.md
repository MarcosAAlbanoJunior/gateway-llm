---
id: ADR-0013
title: Separar web e BFF em módulos e servi-los na mesma origem pelo BFF
status: Aceito
date: 2026-12-14
summary: apps/web e apps/bff são módulos de npm workspaces; em execução o BFF serve o build do web e /api, evitando CORS e cookie cross-site.
modules: [web, bff]
---

# 0013. Separar web e BFF em módulos e servi-los na mesma origem pelo BFF

## Contexto
O padrão BFF (ADR-0008) depende de um cookie de sessão. Front e BFF em origens diferentes exigem
CORS e cookie cross-site, onde esse padrão costuma quebrar.

## Decisão
`apps/web` e `apps/bff` são módulos separados, com build e README próprios, sob npm workspaces na raiz
(um `npm ci`, um lockfile). No compose, o BFF serve o build estático do web e expõe `/api/*`, incluindo
o callback OIDC. Em desenvolvimento, o Vite faz proxy de `/api` para o BFF. O tipo TypeScript do
evento final do chat fica em `apps/web`; o BFF repassa o stream sem interpretá-lo, e um teste de
contrato no ai-core fixa o JSON. Sem pacote compartilhado.

## Alternativas consideradas
- **Container nginx para o web, atrás de proxy reverso:** mesma origem também, mas mais um serviço.
- **Pacote `shared` de tipos:** tende a virar depósito.

## Consequências
- Cookie `SameSite=Lax` sem configuração cross-site.
- O BFF fica responsável por servir estáticos.

## Como validar
Teste de contrato do evento final no ai-core; o fluxo de login funciona com o web servido pelo BFF.
