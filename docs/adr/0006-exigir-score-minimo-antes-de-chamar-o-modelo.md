---
id: ADR-0006
title: Exigir score mínimo de busca antes de chamar o modelo
status: Substituído por ADR-0023
date: 2026-12-14
summary: Abaixo do score mínimo, o ai-core responde "não encontrei" sem chamar o modelo; evita resposta inventada e custo.
modules: [ai-core]
---

# 0006. Exigir score mínimo de busca antes de chamar o modelo

## Contexto
Com contexto fraco, o modelo tende a responder com conhecimento próprio, o que num assistente sobre
documentos internos é resposta inventada, e ainda gasta tokens.

## Decisão
Se o melhor score da busca ficar abaixo do mínimo configurado, o ai-core responde "não encontrei
informação sobre isso nos documentos" com `answeredWithoutModel: true`, sem chamar o modelo.

## Alternativas consideradas
- **Sempre chamar o modelo e confiar no prompt ("diga que não sabe"):** mais simples, mas o modelo
  nem sempre obedece e o custo é pago mesmo assim.

## Consequências
- O limiar precisa de calibração; alto demais gera "não encontrei" com resposta disponível.

## Como validar
Métrica `rag_answered_without_model_total` e recall@k do dataset de avaliação no CI.
