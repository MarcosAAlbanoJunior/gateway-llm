---
id: ADR-0024
title: Explicar em termos gerais o que os documentos não respondem, conferindo a explicação no código
status: Aceito
date: 2026-12-17
summary: O modelo sinaliza, na mesma chamada, que os trechos não respondem; a pergunta sobre a empresa recebe então uma explicação geral com indicação do RH, e o código troca por um texto fixo a que traz dado, lei, nome ou afirmação sobre a empresa.
modules: [ai-core, web]
---

# 0024. Explicar em termos gerais o que os documentos não respondem, conferindo a explicação no código

## Contexto
Passar do score mínimo não garante que o trecho responde: "desconto em academia" traz quatro trechos, e nenhum
serve. O modelo, com eles, às vezes inventava: deu a uma pessoa que não existe o cargo de outra, e respondeu com lei
tirada da memória. Sem trecho, o usuário recebia só "não encontrei" (ADR-0023).

## Decisão
**Saber que os trechos não respondem**
- As instruções pedem `SEM_RESPOSTA` quando o contexto não responde. O ai-core segura o começo da resposta enquanto ele
  pode ser o sinal ou outra recusa ("o contexto não…"). O resto continua chegando aos poucos.
- Na pergunta na negativa ("não tem auxílio-creche?"), o modelo usava o sinal mesmo com a resposta no contexto. Ela
  segue com as instruções anteriores, e o ai-core lê a resposta inteira antes de mostrar, à procura do "não sei".
- Os trechos não responderam? A pergunta segue o caminho da que não achou trecho: é classificada (ADR-0023).

**Responder à pergunta sobre a empresa**
- O modelo explica o assunto em termos gerais e indica o RH. Ele não recebe os trechos nem a conversa, só o assunto.
- `ExplicacaoSemBase` confere o texto inteiro antes de mostrar. Troca por um texto fixo o que traz número, data ou lei
  que o usuário não escreveu, também por extenso; nome próprio, afirmação sobre a empresa ou sobre o que o usuário
  pode, fora da frase que só manda procurar o RH; ou texto em outro alfabeto.
- Se o modelo falhar na explicação, sai o texto fixo.
- A tela mostra "Não encontrei isso nos documentos. Confirme com o RH.", igual para todos os perfis: não revela que
  existe um documento restrito (ADR-0005).

## Medição
`qwen2.5:7b` numa GPU, temperatura 0.

Formas de saber que os trechos não respondem, em `eval/answers.jsonl` e `eval/unanswered.jsonl`, só com as perguntas
que acharam trecho. Cada célula é: com resposta e recusadas / sem resposta e respondidas, em perguntas.

| Forma | `tune` (18 / 27) | `check` (17 / 28) | `check2` (10 / 13) |
|---|---|---|---|
| "Não sei" na resposta, como antes | 0 / 2 | 1 / 2 | 0 / 1 |
| Sinal, sem exemplos | 7 / 0 | 4 / 1 | 3 / 0 |
| Chamada separada, sem exemplos | 8 / 0 | 8 / 0 | 3 / 0 |
| Chamada separada, com exemplos | 6 / 0 | 9 / 0 | 1 / 0 |
| Sinal, com exemplos | 1 / 1 | 3 / 1 | 0 / 0 |

O sinal com exemplos foi escolhido pela `tune`. A separação das perguntas na negativa veio depois de ver a `check`, e
por isso a `check2` tem perguntas novas. Depois, os exemplos passaram a trazer respostas inteiras, porque o modelo
respondia só "sim".

O fluxo inteiro, na versão final:

| O que saiu | `check` (5 vezes) | `check2` (10 vezes) |
|---|---|---|
| Com resposta: pelos documentos | 80 de 85 | 100 de 100 |
| Sem resposta: explicação mostrada | 111 de 165 | 110 de 180 |
| Sem resposta: trocada pelo texto fixo | 44 de 165 | 50 de 180 |
| Sem resposta: pelos documentos | 10 de 165 | 20 de 180 |

- Lidas as explicações mostradas, nenhuma tem dado nem regra da empresa inventados. A meta era zero. A leitura e
  a revisão do código acharam formas que escapavam, e a conferência passou a barrá-las; a tabela é de depois disso.
- O que saiu pelos documentos sem dever são quatro perguntas. Uma está certa: deduziu do manual a resposta que o
  conjunto dizia não haver. As outras usam um trecho parecido: "auxílio-transporte" recebe o valor por quilômetro
  do carro próprio em viagem, "como peço aumento?" recebe a regra de aumento do limite do PIX, e uma negou uma bolsa
  que o manual não cita.
- Na `AvaliacaoDaResposta`, 5 vezes cada pergunta, nenhuma resposta contradiz o documento na `tune` nem na `check`. Na
  `check2`, duas perguntas foram contadas como contradição; lidas, o conteúdo está certo, e uma começa com um "Sim"
  que confunde.

## Alternativas consideradas
- **Conferir só números, datas e leis:** deixava passar "é um benefício oferecido pela empresa" e o cargo inventado de
  uma pessoa.
- **Mostrar só o texto fixo:** nunca inventa, mas não ajuda quem perguntou.
- **Dar os trechos à explicação:** o modelo voltaria a usar o trecho que não serve.

## Consequências
- Pergunta sem resposta nos documentos custa até três chamadas: a tentativa, a classificação e a explicação.
- A explicação e a resposta à pergunta na negativa chegam de uma vez, não aos poucos.
- A conferência erra para o lado seguro: "cesta de Natal" vira texto fixo, por causa do nome próprio.
- Ela não sabe se a explicação está certa. Uma noção errada sem número nem lei passa: uma das respostas
  diz que o vale-transporte "é uma forma de desconto no salário".
- Um trecho parecido ainda pode virar resposta, com a fonte à vista.

## Como validar
`AvaliacaoSemResposta` e `AvaliacaoDaResposta` (o CLAUDE.md diz como), lendo as explicações. `ExplicacaoSemBaseTest`
fixa o que a conferência barra.
