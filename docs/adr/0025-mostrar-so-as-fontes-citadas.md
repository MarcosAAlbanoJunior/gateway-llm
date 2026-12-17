---
id: ADR-0025
title: Mostrar só as fontes citadas, renumeradas na ordem em que aparecem
status: Aceito
date: 2026-12-17
summary: O ai-core lê as citações enquanto a resposta passa, renumera as que existem, tira as que não existem e manda só os trechos citados. Sem citação, vai o trecho com mais palavras em comum com a resposta.
modules: [ai-core, web]
---

# 0025. Mostrar só as fontes citadas, renumeradas na ordem em que aparecem

## Contexto
A tela mostrava todos os trechos acima do score mínimo, quase três por resposta, e em geral só um a sustentava. O
modelo pode citar um número que não recebeu, ou usar um trecho sem citar. A resposta chega aos poucos: o que está
errado tem de sair antes de ser mostrado.

Medido em 465 respostas tiradas dos documentos, com o `qwen2.5:7b` e temperatura 0 (93 perguntas de
`eval/answers.jsonl` e `eval/dataset.jsonl`, 5 vezes cada): toda resposta com citação citou o trecho certo, nenhuma
citou fonte inexistente, e 11, de 3 perguntas, não citaram nada.

## Decisão
- O ai-core segura só o fim do que chegou, enquanto ele pode ser o começo de uma citação. O resto passa direto.
- A citação que existe é renumerada pela ordem em que aparece: a primeira fonte citada é a `[1]`. O evento final leva
  as citadas nessa ordem, e o formato do contrato não muda.
- A citação que não existe sai do texto. Se não sobrar nada, a pergunta segue como sem resposta nos documentos.
- Sem citação válida, a fonte é o trecho que tem mais palavras em comum com a resposta. No empate, o de maior score.
- O resultado do caso de uso guarda também todos os trechos recuperados, para a auditoria (#34). Eles não vão à tela.

## Alternativas consideradas
Para a resposta sem citação, aplicadas às mesmas 465 respostas, como se nenhuma citasse:

| Fonte mostrada | O trecho certo aparece | Trechos por resposta |
|---|---|---|
| O de maior score | 435 | 1 |
| O de mais palavras em comum (escolhida) | 465 | 1 |
| Todos | 465 | 2,9 |

- **Pedir a resposta de novo:** uma chamada a mais, e com temperatura 0 a falta de citação tende a se repetir.
- **Manter o número original e mandá-lo no evento final:** muda o contrato, e a tela mostraria fontes com saltos, como
  `[2]` e `[4]`.

## Consequências
- Na resposta sem citação, o texto continua sem número, com uma fonte embaixo. Se ela juntou dois trechos, só um aparece.
- O código não confere se o trecho citado sustenta a frase: confia no modelo.
- Número com três algarismos ou mais entre colchetes, como `[2027]`, é conteúdo e fica. Com um ou dois, é lido como
  citação, e some se não houver fonte com ele.

## Como validar
`AvaliacaoDasCitacoes`, ao trocar o `CHAT_MODEL`, as instruções do RAG ou a montagem do contexto (o CLAUDE.md diz como).
