---
id: ADR-0002
title: Usar Node.js 26 (LTS) no web e no BFF, com a versão fixada por mise
status: Aceito
date: 2026-12-14
summary: Node 26 é a Active LTS desde 2026-10-28; a versão fica em .node-version, lida por mise, pelo CI e pela imagem Docker.
modules: [web, bff]
---

# 0002. Usar Node.js 26 (LTS) no web e no BFF, com a versão fixada por mise

## Contexto
A linha 26 do Node virou Active LTS em 2026-10-28 e tem suporte até 2029-04-30. A linha 24 entrou em
Maintenance em 2026-10-20 e acaba em 2028-04-30 (ver `docs/research/2026-12-14-versoes-da-stack.md`).
A máquina de desenvolvimento tem Node 24 instalado para outros projetos.

## Decisão
Node 26. A versão fica em `.node-version` na raiz. mise instala e ativa localmente, `setup-node` lê o
arquivo no CI e os Dockerfiles usam `node:26-alpine`. `engines.node` no `package.json` da raiz exige
`>=26`.

## Alternativas consideradas
- **Node 24 já instalado:** zero configuração, mas já está em Maintenance; o projeto nasceria numa
  linha em fim de vida.
- **nvm ou fnm:** resolvem só o Node; mise também gerencia outras ferramentas se precisar.

## Consequências
- Um passo de setup a mais (`mise install`) para quem clona.
- Uma única fonte da versão para máquina, CI e imagem.

## Como validar
O CI usa a versão de `.node-version`, e `npm ci` falha com Node abaixo de 26 por causa de `engines`.
