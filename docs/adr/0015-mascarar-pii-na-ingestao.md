---
id: ADR-0015
title: Mascarar PII na ingestão e na pergunta, e desligar o log de mensagens do LiteLLM
status: Aceito
date: 2026-12-14
summary: O pgvector guarda só texto mascarado; a pergunta é mascarada na entrada; o LiteLLM não exporta conteúdo de mensagens.
modules: [ai-core, litellm]
---

# 0015. Mascarar PII na ingestão e na pergunta, e desligar o log de mensagens do LiteLLM

## Contexto
Documentos internos podem ter CPF, e-mail e telefone. Os chunks vão ao modelo de embedding e ao de
chat, aparecem nas fontes e entram no cache. O callback OpenTelemetry do LiteLLM pode exportar o
conteúdo das mensagens em spans.

## Decisão
O texto extraído é mascarado (regex determinística, marcadores numerados por documento, como
`[CPF_1]`) antes do chunking, e só o texto mascarado é persistido. A pergunta é mascarada na entrada.
O LiteLLM roda com o log de conteúdo de mensagens desligado: `litellm_settings.turn_off_message_logging:
true` em `gateway/litellm/config.yaml`, confirmado na v1.108.31. Sem a opção, essa versão grava o
prompt e a resposta nos atributos dos spans. O link da documentação fica no comentário do `config.yaml`.

## Alternativas consideradas
- **Mascarar só a pergunta e os chunks no momento do prompt:** o original fica no banco, e
  embeddings, fontes e cache recebem PII.

## Consequências
- O sistema não responde perguntas sobre dados pessoais dos documentos, o que é desejado.
- O documento original não é recuperável pelo sistema.

## Como validar
Teste que ingere e pergunta com um CPF e procura o valor nos spans exportados pelo Collector e no
banco; nenhuma ocorrência. Do lado do LiteLLM, `infra/smoke.sh` envia um prompt com um marcador
único e falha se ele aparecer no trace exportado.
