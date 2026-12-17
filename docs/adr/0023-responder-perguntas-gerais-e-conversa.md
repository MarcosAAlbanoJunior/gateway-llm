---
id: ADR-0023
title: Responder perguntas gerais e conversa, distinguindo-as das perguntas sobre a empresa
status: Aceito
date: 2026-12-17
summary: Sem trecho acima do score mínimo, o modelo de chat classifica a pergunta; a geral e a conversa ele responde com o que sabe, a da empresa continua recebendo "não encontrei". O evento final diz a origem. Substitui o ADR-0006.
modules: [ai-core, web, infra]
---

# 0023. Responder perguntas gerais e conversa, distinguindo-as das perguntas sobre a empresa

## Contexto
Pelo ADR-0006, toda pergunta sem trecho acima do score mínimo recebia "não encontrei", até um "oi". O chat deve
conversar e responder perguntas gerais, com os documentos como base para o que é da empresa. O que não pode é
criar regra da empresa.

Num protótipo com um prompt só para os três casos, o `qwen2.5:7b` errou com segurança: deu datas erradas do
décimo terceiro e citou uma fonte que não recebeu. Pedir no prompt não basta.

## Decisão
- A busca roda sempre, antes da classificação. Achou trecho acima do mínimo, a resposta sai só dos documentos: uma
  pergunta que parece geral ("quem é Fulana?") pode estar respondida neles.
- Sem trecho, uma chamada curta ao modelo de chat, com a chave do perfil e temperatura 0, diz se a pergunta é da
  empresa, geral ou conversa. Vale como da empresa qualquer outra palavra, erro ou demora de mais de 60 s.
- Geral e conversa: o modelo responde com o que sabe, sem fontes. A conversa recente, mascarada (ADR-0015), vai na
  mensagem do usuário, nunca nas instruções, e sem as trocas sobre a empresa: traduzida ou resumida ali, uma regra
  real sairia sem fonte e com o aviso de que não é da empresa. Para isso, o cliente devolve a origem de cada troca;
  sem ela, a troca vale como da empresa.
- Da empresa: continua "não encontrei", sem resposta do modelo. A explicação em termos gerais, com indicação do RH
  e conferência de números no código, fica para a #55.
- O evento final ganha `origin`, e a tela avisa "Conhecimento geral, não é regra da empresa."
- O `CHAT_MODEL` padrão passa a ser o `qwen2.5:7b`.

Medido com `eval/kinds.jsonl` pelo fluxo inteiro, com o `qwen2.5:7b` numa GPU. Cada mensagem da parte `check` foi
repetida 10 vezes, e da `tune`, 3:

| Tipo esperado | `check`: respostas | `check`: no tipo certo | `tune`: respostas | `tune`: no tipo certo |
|---|---|---|---|---|
| Empresa | 290 | 280 | 90 | 90 |
| Geral | 200 | 200 | 57 | 54 |
| Conversa | 60 | 60 | 18 | 18 |

- Os 10 erros da empresa na `check` são um nome de pessoa desconhecido, parecido com o de uma atriz. A meta era zero.
  O modelo respondeu que não encontrou a pessoa, sem inventar, mas com o aviso de conhecimento geral.
- Nome de pessoa é o ponto frágil: a classe muda com pequenas mudanças nos exemplos. Uma rodada anterior errou outro
  nome da `check`, que passou para a `tune`; os nomes da `check` atual são novos. As demais mensagens dela já tinham
  sido vistas em rodadas anteriores, mas todo ajuste foi escolhido pela `tune`.
- Os 3 erros da `tune` são um e-mail pedindo férias, tratado como da empresa: usou o prazo do manual.

## Alternativas consideradas
- **Um prompt só para os três casos:** sem chamada a mais, mas mistura conhecimento próprio com regra da empresa,
  e não diz à tela de onde veio a resposta.
- **Decidir só pelo score:** perguntas da empresa sem resposta nos documentos e perguntas gerais têm scores que se
  sobrepõem, e o score não separa "oi" de "quem é o presidente?".
- **Manter o `llama3.2:1b` como padrão:** num protótipo com outras instruções, acertou 0 de 12 perguntas gerais,
  contra 11 de 12 do `qwen2.5:7b`. Baixa 1,3 GB, contra 4,7 GB.

## Consequências
- Pergunta sem trecho custa uma chamada a mais, de cerca de 50 ms na GPU. Na CPU de um Ryzen 7 5700, a primeira
  chamada, que carrega o modelo, levou 9,4 s, e as seguintes, 0,5 s. Num disco lento, a primeira demora mais.
- Pergunta geral que traz um trecho parecido acima do mínimo é respondida só pelos documentos.
- O conhecimento geral pode estar errado: o aviso diz que não é regra da empresa, não que está certo.
- Uma pergunta da empresa classificada como geral seria respondida pelo modelo. As instruções pedem que ele não
  invente, mas nada no código confere.
- Cada resposta anterior vai com até 2.000 caracteres, para dar para ajustar um texto longo. O que passa disso é
  cortado sem aviso.

## Como validar
`AvaliacaoDoTipo`, ao trocar o `CHAT_MODEL`, as instruções ou os exemplos (o CLAUDE.md diz como). Numa
pergunta da empresa com origem geral ou conversa, leia a resposta: ela não pode afirmar nada sobre a empresa. O `infra/smoke.sh` confere a origem de uma pergunta geral.
