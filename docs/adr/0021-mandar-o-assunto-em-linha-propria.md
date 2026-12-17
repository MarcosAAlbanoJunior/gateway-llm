---
id: ADR-0021
title: Usar o assunto da conversa na busca e mandá-lo em linha própria ao modelo que responde
status: Aceito
date: 2026-12-17
summary: O modelo de chat diz só o assunto que falta na pergunta de continuação; ele vai na frente da pergunta na busca e numa linha própria para o modelo que responde, porque colado na pergunta gerava resposta que nega o documento. Substitui o ADR-0020.
modules: [ai-core, bff, web]
---

# 0021. Usar o assunto da conversa na busca e mandá-lo em linha própria ao modelo que responde

## Contexto
Uma pergunta de continuação ("e qual o valor dele?") não diz do que trata, e a busca traz o trecho errado. O
ADR-0020 resolveu a busca: o modelo de chat diz só o assunto que falta, e ele vai na frente da pergunta. A
medição que escolheu essa forma, contra reescrever a pergunta e juntar a anterior, está lá e continua valendo.

O mesmo texto, com o assunto colado, ia também ao modelo que responde. Com ele, "benefícios da empresa: nao tem
auxilio creche por exemplo ?" recebia "o auxílio-creche não é oferecido pela empresa", com o trecho certo em 1º.

`eval/answers.jsonl` tem perguntas com a resposta esperada. A tabela é das 21 de continuação, 10 vezes cada, com o
`qwen2.5:7b` numa GPU, no formato certas / contradizem o documento / ambíguas ou sem resposta. Com as 11 da parte
`tune` se escolheu a forma; as 10 da `check` ficaram para conferir:

| Como o assunto chega a quem responde | Temperatura padrão: `tune` | Temperatura padrão: `check` | Temperatura 0: `tune` | Temperatura 0: `check` |
|---|---|---|---|---|
| Colado na pergunta, como era | 60 / 3 / 47 | 68 / 6 / 26 | 60 / 0 / 50 | 62 / 9 / 29 |
| Não chega | 68 / 2 / 40 | 75 / 7 / 18 | 50 / 0 / 60 | 80 / 10 / 10 |
| Entre parênteses, depois da pergunta | 91 / 3 / 16 | 76 / 4 / 20 | 100 / 0 / 10 | 70 / 10 / 20 |
| **Numa linha antes da pergunta** | **90 / 0 / 20** | **82 / 4 / 14** | **90 / 0 / 20** | **80 / 0 / 20** |

As instruções do prompt foram medidas com os acentos certos. Até esta mudança, o modelo as recebia corrompidas ("VocÃª
Ã©"), porque o Spring Boot lê `.properties` em ISO-8859-1. Elas agora ficam em `prompt-rag.yml`. A linha "como era" mostra
a forma antiga já com o texto corrigido.

## Decisão
Quando já há conversa, o ai-core pede ao modelo de chat só o assunto que falta na pergunta.

- **Na busca**, ele vai na frente da pergunta: `auxílio-creche: e qual o valor dele?`.
- **Para o modelo que responde**, vai numa linha própria: `Assunto da conversa: auxílio-creche`, e na seguinte
  `Pergunta: e qual o valor dele?`.
- As palavras do usuário nunca mudam.
- Na primeira pergunta não há chamada a mais. Se nada falta, o modelo diz "nenhum" e a pergunta segue como veio.
- É descartado o que não parece um assunto (mais de 80 caracteres ou mais de uma linha), já está na pergunta ou
  não tem nenhuma palavra da conversa. A comparação ignora acentos: "auxilio creche" já diz "auxílio-creche".
- O `POST /chat` aceita em `history` até 3 trocas, com até 500 caracteres por texto, e recusa com 400 o que
  passa. O web corta antes, no fim de uma palavra e sem deixar um número no fim, para não mandar metade de um CPF
  ou telefone, que escaparia do mascaramento.
- O web manda cada pergunta anterior já com o assunto com que ela foi entendida, para uma sequência de
  continuações não o perder quando a pergunta que o disse sai das 3 trocas.
- O fim da sessão, por saída ou por 401, limpa a conversa em todas as abas.
- A conversa é mascarada junto com a pergunta, numa numeração só (ADR-0015), e vai numa mensagem de usuário.
  Serve só para achar o assunto: não entra no prompt da resposta nem nas fontes, e a busca segue filtrada pelos
  grupos do perfil (ADR-0005).
- A chamada que acha o assunto usa a chave do perfil (ADR-0014), temperatura 0, 30 s no máximo e nenhuma nova
  tentativa. Se falhar, a pergunta segue como veio; o erro aparece no trace, só com o tipo (ADR-0019).
- O evento final traz o assunto em `subject`, e a tela o mostra. `usage` continua só com os tokens da resposta.

## Alternativas consideradas
- **Manter colado na pergunta:** numa pergunta negativa, o modelo junta o assunto com a negação. No `tune`,
  nenhuma das 50 respostas a negativas de continuação saiu claramente certa, em nenhuma temperatura.
- **Não mandar o assunto a quem responde:** a busca acerta, mas "e qual o valor dele?" recebe "não sei".
- **Entre parênteses, depois da pergunta:** a melhor no `tune` com temperatura 0, mas contradisse o documento em
  10 de 100 no `check`.
- **Regra no prompt para perguntas negativas:** gerou "Não, tem auxílio-creche", que é ambíguo.
- **Reescrever a pergunta, juntar a anterior ou mandar a conversa só a quem responde:** perderam no ADR-0020.

## Consequências
- O caso que motivou a mudança passa a ser respondido certo: 20 de 20 na avaliação e 20 de 20 na aplicação.
- Com o código novo e 20 repetições, as 41 perguntas não tiveram resposta que contradiz o documento: no `tune`, 360
  certas e 60 ambíguas; no `check`, 320 e 80. Achar o assunto manteve o placar do ADR-0020.
- A forma não basta sozinha: com a temperatura padrão ela ainda contradisse 4 de 100 no `check`. Ela conta com a
  temperatura 0 do ADR-0022.
- Sobram respostas ambíguas, como "Não, a empresa paga R$ 120": a informação está certa, mas começa com "não".
- Continuam valendo, do ADR-0020: 1 a 2 s a mais por continuação numa CPU; o modelo às vezes põe um assunto que
  não falta, e o `subject` na tela o deixa à vista; quem voltar a um assunto de mais de 3 trocas atrás precisa
  repeti-lo; a conversa vem do cliente, que pode inventá-la, mas só muda a busca dentro do que o perfil já vê.
- O cache semântico (ADR-0012) precisa usar a pergunta com o assunto como chave, não a digitada.

## Como validar
`AvaliacaoDaResposta` refaz a tabela acima, e `AvaliacaoDaContinuacao`, a da busca (o CLAUDE.md diz como).
`ConversarTest` fixa o que vai à busca e o que vai ao modelo. A classe de cada resposta sai de padrões de texto, que
erram às vezes (`ClassificacaoDaRespostaTest` fixa os casos conhecidos): leia as respostas na saída de erro antes de tirar conclusão. As perguntas são poucas e foram escritas
no projeto: uma a mais ou a menos não separa duas opções.
