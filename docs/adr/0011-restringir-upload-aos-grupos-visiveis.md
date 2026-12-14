---
id: ADR-0011
title: Aceitar upload só para grupos que o usuário enxerga e registrar o autor pelo sub
status: Aceito
date: 2026-12-14
summary: O ai-core recusa upload para grupo fora do alcance do perfil; uploaded_by e spans levam só o sub do JWT, nunca nome ou e-mail.
modules: [ai-core, web]
---

# 0011. Aceitar upload só para grupos que o usuário enxerga e registrar o autor pelo sub

## Contexto
O usuário escolhe o grupo de acesso no upload. Sem regra, um analista grava documento em `gestores`,
que depois não consegue ler nem conferir. Nome e e-mail do usuário são dado pessoal.

## Decisão
O ai-core aceita o upload só para grupos que a função de ADR-0010 dá ao perfil, e responde 403 caso
contrário. O web filtra o seletor só por conveniência. `uploaded_by` guarda o `sub` do JWT, e o mesmo
vale para atributos de span (`enduser.id`). Exclusão e edição de documentos ficam fora do escopo.

## Alternativas consideradas
- **Upload livre para qualquer grupo:** permite escrever onde não se lê.
- **Guardar username ou e-mail:** legível, mas leva dado pessoal à auditoria e aos traces.

## Consequências
- Para saber quem é o autor, é preciso consultar o Keycloak pelo `sub`.

## Como validar
Teste do caso de uso: analista enviando para `gestores` recebe 403; gravação usa o `sub`.
