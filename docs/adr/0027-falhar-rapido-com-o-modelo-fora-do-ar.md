---
id: ADR-0027
title: Falhar rápido quando o modelo está fora do ar
status: Aceito
date: 2026-12-17
summary: Na pergunta do chat, só o ai-core decide se tenta de novo, e por padrão não tenta. Erro 5xx ou falta de conexão interrompe a pergunta; tempo esgotado não, porque o modelo pode estar carregando.
modules: [ai-core, gateway, infra]
---

# 0027. Falhar rápido quando o modelo está fora do ar

## Contexto
Com o Ollama parado, uma pergunta de continuação levava 2 min 13 s para dar erro. Medido, de dentro para fora:

| Camada | O que acontecia | Tempo |
|---|---|---|
| Rede do compose | O nome `ollama` deixa de existir, e cada consulta de DNS espera resposta de fora | 3,9 s por consulta, 7 s por tentativa |
| LiteLLM | 2 novas tentativas por padrão | 25 a 37 s por chamada |
| LiteLLM, logo depois de o Ollama parar | O IP antigo fica 300 s no cache de DNS, e a conexão a ele espera sem resposta | 72 s na primeira chamada, já sem novas tentativas |
| ai-core | O embedding tinha 2 novas tentativas e 60 s de limite em cada; a falha na procura do assunto era ignorada, e a pergunta seguia | o resto |

O limite não pode ser curto. Nesta máquina, o modelo frio respondeu em 2 s na GPU e 5 s na CPU com os arquivos já na
memória do sistema, mas em 56 s lendo do disco, depois de reiniciar o contêiner.

## Decisão
- **Fora do ar** é erro HTTP 5xx do LiteLLM ou falta de conexão com ele. A pergunta para ali e a tela mostra o erro,
  qualquer que seja a chamada: assunto, alcance, tipo, embedding ou resposta. Isto vale sobre o que os ADRs 0021, 0023 e
  0026 dizem da falha dessas chamadas. A exceção é a explicação sem base (ADR-0024): o texto fixo sai sem esperar.
- **Tempo esgotado** e os outros erros não são prova disso. Assunto, alcance e tipo seguem como nesses ADRs.
- O LiteLLM não tenta de novo (`num_retries: 0`). Quem decide é o ai-core, por variável de ambiente:

| Variável | Padrão | Vale para |
|---|---|---|
| `EMBEDDING_TIMEOUT` | 120 s | Cada tentativa de embedding da pergunta |
| `EMBEDDING_MAX_RETRIES` | 0 | Novas tentativas dele |
| `CHAT_FIRST_TEXT_TIMEOUT` | 120 s | A resposta, até o primeiro texto |
| `CHAT_MAX_RETRIES` | 0 | Novas tentativas da resposta, antes de ela começar |

- A resposta inteira pode levar 5 min, o limite do SSE. O padrão do Spring AI, 60 s, vale também para o streaming e
  cortaria uma resposta longa.
- No compose, o contêiner do LiteLLM espera o DNS por 1 s, tenta uma vez e guarda o resultado por 1 s
  (`AIOHTTP_TTL_DNS_CACHE`).
- A ingestão não usa esses limites. Fica com os padrões do Spring AI: 60 s por lote e 2 novas tentativas.

## Alternativas consideradas
- **Só encurtar os limites de tempo:** um limite de 10 s transformaria em erro toda carga do modelo a partir do disco.
- **Consultar a saúde do Ollama antes de cada pergunta:** o ai-core só fala com o LiteLLM (ADR-0003), e a consulta
  custaria tempo em toda pergunta para ganhar só na que falha.
- **Guardar entre perguntas que o modelo caiu:** a pergunta feita logo depois da volta dele falharia à toa.

## Consequências
| Ollama parado | Antes | Depois |
|---|---|---|
| Pergunta de continuação | 2 min 13 s | 1,5 a 2,2 s |
| Primeira pergunta | não medido | 1,9 a 2,1 s |

- Modelo frio não deu erro em pergunta de continuação: 7 s na GPU e 1 min 9 s na CPU.
- A ingestão de um documento de 470 trechos, com o modelo frio na CPU, terminou em 48 s.
- Um erro 5xx passageiro agora interrompe a pergunta, que antes seguiria sem o assunto ou o alcance.
- Com o Ollama travado, sem responder nem recusar, a espera ainda é a dos limites de tempo.

## Como validar
`LimitesDoModeloTest` e `ConversarTest.comOModeloForaDoArDevePararNaPrimeiraChamadaQueFalha`. À mão: pare o Ollama com
`docker compose -f infra/docker-compose.yml stop ollama`, pergunte no chat e conte o tempo até o erro. Faça antes uma
pergunta que funcione: sem ela, o cache de DNS está vazio e o caso mais lento não aparece.
