---
id: ADR-0019
title: Propagar um trace por pergunta, com instrumentação que não registra conteúdo
status: Aceito
date: 2026-12-15
summary: O BFF cria o span à mão e o ai-core usa as observações do Spring AI, menos a do pgvector e a do cliente HTTP do chat; assim cada pergunta é um trace só, do BFF ao LiteLLM, sem texto nem credencial.
modules: [bff, ai-core]
---

# 0019. Propagar um trace por pergunta, com instrumentação que não registra conteúdo

## Contexto
A §6.1 da SPEC pede um trace por pergunta e proíbe texto de pergunta, resposta ou documento nos spans. Até a
Fase 2, o ai-core e o LiteLLM exportavam traces separados, e o BFF, nenhum. A instrumentação pronta encadeia os
serviços, mas cada biblioteca decide o que registra, e algumas registram o que não pode sair.

## Decisão
Cada serviço continua o `traceparent` (W3C) que recebe, e a instrumentação pronta só entra onde não leva conteúdo.

- **BFF:** um span por requisição de `/api`, criado à mão com a API do OpenTelemetry, só com método, rota e
  status. Ele termina quando a conexão fecha, então cobre o streaming inteiro. Resposta interrompida sai marcada com erro.
- **ai-core:** as observações do Spring Boot e dos modelos do Spring AI (`gen_ai.*`, com modelo e tokens). A
  virtual thread que responde o streaming recebe o contexto da requisição.
- **Chat no LiteLLM:** o `traceparent` vai como cabeçalho de cada pedido. No streaming, o SDK da OpenAI troca de
  thread antes de o cliente HTTP do Spring AI capturar o contexto, e o span desse cliente abriria outro trace;
  por isso a observação dele fica desligada no chat.
- **Erros no ai-core:** o span leva só o tipo da exceção. A mensagem e a pilha são retiradas na saída de todo span,
  porque o banco e os provedores podem repetir nelas o texto que receberam.
- **Fora do trace:** a busca no `PgVectorStore`, cujo span levaria o texto da pergunta, os filtros do Spring
  Security e as checagens de saúde.

## Alternativas consideradas
- **Instrumentação automática de HTTP no BFF** (`@opentelemetry/instrumentation-http`): menos código, mas
  registra a URL, e a do callback do login leva o código de autorização. Também exige um hook de carregamento
  de módulos por causa do ESM.
- **Agente Java do OpenTelemetry:** instrumenta quase tudo sem código. Somaria uma segunda fonte de spans à do
  Micrometer, que já vem com o Spring, e o que cada biblioteca registra ficaria fora do controle do projeto.
- **Filtrar o conteúdo no collector:** o texto já teria saído do serviço, e um atributo novo passaria até
  alguém lembrar de filtrá-lo.

## Consequências
- O `traceId` do evento final abre a pergunta inteira no Tempo, com o tempo de cada serviço.
- Span novo é decisão de código. Ligar a observação de outra biblioteca exige conferir o que ela registra.
- O BFF abre sempre um trace novo: ainda não continua o do navegador.
- Para ver a mensagem de um erro, é preciso ir ao log do serviço, pelo horário do span.
- Com o collector fora do ar, os spans se perdem e o chat segue normal.

## Como validar
`TraceUnicoTest` confere, com um LiteLLM falso, que o embedding e o chat levam o trace recebido, que a checagem de
saúde não gera span e que nenhum leva pergunta, documento, resposta, token ou mensagem de erro. `trace.test.ts` confere o mesmo no BFF.
Se o `TraceUnicoTest` passar com a observação do cliente HTTP ligada no chat, o cabeçalho manual pode sair.
