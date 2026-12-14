---
id: ADR-0010
title: Dar um perfil por usuário e mapear perfil para grupos de acesso no domínio
status: Aceito
date: 2026-12-14
summary: Cada usuário tem exatamente um realm role (analista ou gestor); uma função pura do domínio mapeia perfil para grupos, de forma hierárquica.
modules: [ai-core]
---

# 0010. Dar um perfil por usuário e mapear perfil para grupos de acesso no domínio

## Contexto
Dois conceitos: o **perfil** (analista, gestor) define chave do LiteLLM, labels de métrica e o
`profile` do dataset; o **grupo de acesso** (`publico`, `analistas`, `gestores`) é o filtro da busca.
No Keycloak um usuário pode ter vários papéis.

## Decisão
Cada usuário tem exatamente um realm role de perfil. Token sem nenhum ou com mais de um recebe 403.
Uma função pura do domínio mapeia, de forma hierárquica:
`analista -> {publico, analistas}` e `gestor -> {publico, analistas, gestores}`.

## Alternativas consideradas
- **Keycloak groups como claim, lista direto no filtro:** mais flexível, mas a regra que protege os
  documentos sai do código para a configuração, e o "uma chave por perfil" deixa de valer.

## Consequências
- Regra testável em milissegundos e versionada.
- Novo perfil exige mudança de código, o que aqui é desejado.

## Como validar
Testes unitários da função de mapeamento e do 403 para zero ou vários perfis.
