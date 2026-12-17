---
id: ADR-0020
title: Pôr na pergunta de continuação o assunto que falta, achado pelo modelo de chat
status: Substituído por ADR-0021
date: 2026-12-16
summary: O modelo de chat diz só o assunto que falta ("auxílio-creche"), e ele vai na frente da pergunta do usuário, que não muda; reescrever a pergunta inteira trocava a pergunta por uma anterior, e juntar a pergunta anterior arrastava o assunto antigo.
modules: [ai-core, bff, web]
---

# 0020. Pôr na pergunta de continuação o assunto que falta, achado pelo modelo de chat

## Contexto
O `POST /chat` recebia só a última pergunta. Depois de "Existe auxílio-creche?", a pergunta "e qual o valor
dele?" buscava sem assunto, trazia o vale-refeição e respondia R$ 42, com fonte. O certo era R$ 650. Mandar a
conversa só ao modelo que responde não resolve: a busca já teria trazido o trecho errado.

`eval/conversations.jsonl` tem perguntas feitas no meio de uma conversa. As instruções foram ajustadas com 48
delas (`tune`). A tabela é de outras 38 (`check`), com o `qwen2.5:7b` e o `embeddinggemma`, numa CPU:

| Opção | Depende da conversa: 1º / acima do corte | Muda de assunto: 1º | Já completa: 1º | Sem resposta que passam do corte | Trocou a pergunta | Tempo a mais: mediana / p95 |
|---|---|---|---|---|---|---|
| Sem conversa, como era | 11 / 9 de 14 | 8 de 9 | 6 de 6 | 2 de 9 | 0 | 0 |
| Juntar a pergunta anterior | 14 / 14 de 14 | 1 de 9 | 2 de 6 | 9 de 9 | 0 | 0 |
| Reescrever, só com as perguntas | 14 / 14 de 14 | 0 de 9 | 1 de 6 | 9 de 9 | 28 de 38 | 1,9 / 2,4 s |
| Reescrever, com as respostas | 14 / 13 de 14 | 5 de 9 | 4 de 6 | 6 de 9 | 9 de 38 | 2,3 / 3,1 s |
| **Achar o assunto que falta** | **14 / 13 de 14** | **7 de 9** | **6 de 6** | **2 de 9** | **0** | **1,4 / 2,2 s** |

"Trocou a pergunta" conta as vezes em que o modelo devolveu uma pergunta anterior no lugar da atual. No recall@4, a
opção escolhida acerta as 29 que têm resposta; sem conversa são 28, e juntando a pergunta anterior também.

Com o `llama3.2:1b`, o padrão do `.env.example`, a opção escolhida ajuda menos (11 de 14 acima do corte, em 0,4 s)
e não piora as 24 perguntas que não dependem da conversa: 8 de 9, 6 de 6 e 2 de 9, como sem conversa.

## Decisão
Quando já há conversa, o ai-core pede ao modelo de chat só o assunto que falta na pergunta e o põe na frente
dela: `auxílio-creche: e qual o valor dele?`. Esse texto vai à busca e ao modelo que responde. As palavras do
usuário nunca mudam.

- Na primeira pergunta não há chamada a mais. Se nada falta, o modelo diz "nenhum" e a pergunta segue como veio.
- O `POST /chat` aceita em `history` até 3 trocas, com até 500 caracteres por texto, e recusa com 400 o que
  passa. O web corta antes, no fim de uma palavra e sem deixar um número no fim, para não mandar metade de um CPF
  ou telefone, que escaparia do mascaramento.
- O web manda cada pergunta anterior já com o assunto com que ela foi entendida. Assim uma sequência de
  continuações não o perde quando a pergunta que o disse sai das 3 trocas. Nas 6 conversas longas do `check`
  (`long`), o placar é o mesmo com ou sem isso (5 certas em 1º), mas os scores das certas sobem.
- O fim da sessão, por saída ou por 401, limpa a conversa em todas as abas.
- A conversa é mascarada junto com a pergunta, numa numeração só (ADR-0015), e vai numa mensagem de usuário. Serve só para achar o assunto: não entra no
  prompt da resposta nem nas fontes, e a busca segue filtrada pelos grupos do perfil (ADR-0005).
- A chamada usa a chave do perfil (ADR-0014), temperatura 0, 30 s no máximo e nenhuma nova tentativa. Se falhar,
  a pergunta segue como veio; o erro aparece no trace, só com o tipo (ADR-0019).
- O que não parece um assunto (mais de 80 caracteres ou mais de uma linha), já está na pergunta ou não tem
  nenhuma palavra da conversa é descartado.
- O evento final traz o assunto em `subject`, e a tela o mostra. `usage` continua só com os tokens da resposta.

## Alternativas consideradas
- **Juntar a pergunta anterior:** não chama o modelo e acerta as continuações. Mas arrasta o assunto antigo
  quando a conversa muda, e toda pergunta sem resposta passa do score mínimo, o que anula o ADR-0006.
- **Reescrever a pergunta:** é a técnica mais comum. Um modelo de 7B às vezes devolve uma pergunta anterior, e a
  resposta sai certa para outra pergunta. Pode valer com um modelo maior; a avaliação mede.
- **Mandar a conversa só ao modelo que responde:** não muda a busca, que é onde está o erro.

## Consequências
- Perguntas de continuação acham o trecho certo, ao custo de 1 a 2 s a partir da segunda pergunta, numa CPU.
- O modelo às vezes põe um assunto que não falta: 2 das 24 perguntas independentes do `check`. Havendo um trecho
  certo, ele costuma continuar no contexto. Sem ele, a pergunta pode passar do score mínimo, e cabe ao modelo
  dizer que não sabe. O `subject` na tela deixa o engano à vista.
- Quem voltar a um assunto de mais de 3 trocas atrás precisa repeti-lo.
- A conversa vem do cliente, que pode inventá-la. Ela só muda o que se busca, dentro do que o perfil já vê.
- O cache semântico (ADR-0012) precisa usar a pergunta com o assunto como chave, não a digitada.

## Como validar
`AvaliacaoDaContinuacao` refaz a tabela (o CLAUDE.md diz como rodar). `ConversarTest` cobre a falha, o
mascaramento e a primeira pergunta; `TraceUnicoTest` e o `infra/smoke.sh`, que a conversa não chega a nenhum span.
As conversas são poucas e foram escritas no projeto: uma a mais ou a menos não separa duas opções.
