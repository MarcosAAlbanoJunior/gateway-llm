---
id: ADR-0005
title: Aplicar o controle de acesso na query de busca, nunca no prompt
status: Aceito
date: 2026-12-14
summary: O filtro por access_group vai na própria query do pgvector; trecho que o usuário não pode ver nunca chega ao modelo.
modules: [ai-core]
---

# 0005. Aplicar o controle de acesso na query de busca, nunca no prompt

## Contexto
Os documentos têm grupos de acesso (`publico`, `analistas`, `gestores`). Instruir o modelo a ignorar
trechos restritos não é controle: o modelo pode vazar o que recebeu.

## Decisão
A busca no pgvector recebe os grupos permitidos ao solicitante (ver ADR-0010) e os aplica como
filtro de metadados na mesma query da similaridade.

## Alternativas consideradas
- **Filtrar depois da busca, no código:** o top-k pode vir só com trechos restritos e esvaziar o
  resultado, e um bug no filtro vaza conteúdo.
- **Instruir o modelo no prompt:** não é controle de acesso.

## Consequências
- O modelo, as fontes na tela e o cache só veem conteúdo permitido.
- Toda nova consulta ao pgvector precisa receber os grupos; a porta de busca exige o parâmetro.

## Como validar
Caso do dataset de avaliação em que o analista pergunta por documento de gestores e não recupera
nada, e teste de integração do adapter com documentos dos três grupos.
