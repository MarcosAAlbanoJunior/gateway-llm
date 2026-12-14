---
id: ADR-0003
title: Passar toda chamada a modelo de chat e de embedding pelo LiteLLM Proxy
status: Aceito
date: 2026-12-14
summary: Nenhum módulo fala direto com um provedor; o LiteLLM centraliza chaves, orçamento, rate limit, fallback e custo.
modules: [ai-core, litellm]
---

# 0003. Passar toda chamada a modelo de chat e de embedding pelo LiteLLM Proxy

## Contexto
O projeto pratica o que uma plataforma corporativa de IA precisa: controle de custo, limite de uso,
troca de provedor sem mudar código e um ponto único de saída para auditoria. Os modelos são Ollama
local e, opcionalmente, um provedor externo.

## Decisão
O ai-core é o único módulo que conhece a URL do LiteLLM, e o faz pela API compatível com OpenAI
(`spring.ai.openai.base-url`). Chat e embeddings passam pelo gateway. Nenhum módulo tem chave de
provedor.

## Alternativas consideradas
- **Chamar Ollama e provedores direto pelo Spring AI:** menos infraestrutura, mas orçamento, rate
  limit, fallback e custo por chave teriam de ser reescritos no ai-core.
- **Outro gateway (ex.: proxy próprio):** mais código para manter, sem ganho de aprendizado aqui.

## Consequências
- Mais um container e mais um ponto de falha no caminho de toda requisição.
- Troca de modelo ou provedor vira mudança de `config.yaml`, não de código.

## Como validar
Nenhuma URL de provedor ou de Ollama aparece na configuração do ai-core; só a do LiteLLM.
