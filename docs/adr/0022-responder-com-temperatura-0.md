---
id: ADR-0022
title: Responder com temperatura 0, configurável
status: Aceito
date: 2026-12-17
summary: A resposta do chat usa temperatura 0 por padrão (CHAT_TEMPERATURE); com a do modelo, a mesma pergunta ora acertava, ora negava o documento.
modules: [ai-core, infra]
---

# 0022. Responder com temperatura 0, configurável

## Contexto
O ai-core não definia a temperatura da resposta, e valia a padrão do modelo. A mesma pergunta, com os mesmos
trechos, ora acertava, ora dizia o contrário do documento.

Medido com `eval/answers.jsonl`, 10 vezes cada pergunta, com o `qwen2.5:7b` numa GPU e o assunto da conversa em
linha própria (ADR-0021). O formato é certas / contradizem o documento / ambíguas ou sem resposta:

| Temperatura | Continuação, `tune` (110) | Sem conversa antes, `tune` (100) | Continuação, `check` (100) | Sem conversa antes, `check` (100) |
|---|---|---|---|---|
| Padrão do modelo | 90 / 0 / 20 | 85 / 2 / 13 | 82 / 4 / 14 | 81 / 3 / 16 |
| 0,4 | 90 / 0 / 20 | 85 / 0 / 15 | não medido | não medido |
| 0,2 | 90 / 0 / 20 | 86 / 1 / 13 | não medido | não medido |
| **0** | **90 / 0 / 20** | **90 / 0 / 10** | **80 / 0 / 20** | **80 / 0 / 20** |

Acima de 0, o modelo também respondeu algumas vezes em chinês.

## Decisão
A resposta usa temperatura 0. `CHAT_TEMPERATURE` muda o valor; sem ela, vale 0. A chamada que acha o assunto da
conversa continua sempre em 0 (ADR-0021).

## Alternativas consideradas
- **Padrão do modelo:** texto mais variado, mas contradiz o documento em parte das vezes, e muda com o modelo.
- **0,2 e 0,4:** quase iguais a 0 nas certas, sem vantagem que pague a variação.

## Consequências
- Nenhuma resposta contradisse o documento na medição, e o resultado fica quase sempre igual.
- Não é garantia de resposta idêntica: na GPU, o mesmo prompt deu respostas diferentes algumas vezes.
- Um erro também se repete: quem perguntar de novo tende a receber a mesma resposta.
- No `check`, 0 tem menos certas do que o padrão e mais ambíguas. Preferimos a ambígua à que nega o documento.
- A conversa além dos documentos (#49) pode pedir outro valor; meça antes de mudar.

## Como validar
`AvaliacaoDaResposta`, ao trocar o `CHAT_MODEL` ou as instruções (o CLAUDE.md diz como).
`LiteLlmModeloDeChatTest` confere que o valor configurado chega ao LiteLLM.
