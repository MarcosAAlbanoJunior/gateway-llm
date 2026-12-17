---
id: ADR-0026
title: Ler o documento inteiro quando a pergunta é ampla ou os trechos não respondem
status: Aceito
date: 2026-12-17
summary: O modelo diz se a pergunta pede vários itens; se pede, uma segunda busca traz inteiro o documento que mais casou com ela. O mesmo vale antes de dizer que não encontrou. Há limite de buscas, trechos e tempo, e a tela avisa quando ele corta.
modules: [ai-core, web, infra]
---

# 0026. Ler o documento inteiro quando a pergunta é ampla ou os trechos não respondem

## Contexto
Toda pergunta fazia uma busca e levava no máximo 4 trechos ao modelo. "Quais benefícios a empresa possui?" precisa dos
9 trechos do manual, e a resposta saía incompleta. Aumentar o número de trechos não resolve: mesmo com 16, só 73 dos
89 itens esperados chegavam ao contexto, porque o score mínimo corta parte do documento certo.

O Ollama reserva 4.096 tokens por padrão, para o pedido e a resposta, e corta o que passa disso sem avisar.

## Decisão
- Achados os primeiros trechos, uma chamada curta ao modelo de chat diz se a pergunta pede uma informação ou várias
  (lista, resumo, comparação, tema inteiro). Se a chamada falhar, vale "uma".
- Se pede várias, uma segunda busca traz os trechos do documento que mais casou com a pergunta (maior soma de scores),
  sem score mínimo e na ordem do documento. Os trechos achados nos outros documentos continuam no contexto.
- Se pede uma e o modelo diz que os trechos não respondem (ADR-0024), a mesma busca é feita antes de desistir. Se
  pede várias e o documento inteiro não responde, o modelo tenta ainda só com os trechos achados.
- A leitura do documento é uma busca exata por `document_id`. O índice HNSW é aproximado, e numa base grande poderia
  deixar trechos de fora sem aviso.
- Toda busca leva os grupos do perfil na query (ADR-0005). O modelo não escolhe documento, grupo nem texto de busca.
- Limites, por variável de ambiente: `RAG_MAX_SEARCHES` (2), `RAG_MAX_CHUNKS` (12) e `RAG_SEARCH_TIME_LIMIT` (60 s,
  contados do começo da pergunta, para caber a carga do modelo na CPU). Se a pergunta é ampla e um limite, ou uma
  falha, impede de ler o documento inteiro, ficam os trechos mais parecidos, o evento final leva `incomplete: true` e a
  tela avisa.
- Na pergunta ampla, o item da resposta sem citação própria ganha a fonte com mais palavras em comum, com peso dobrado
  para o título da seção. O modelo costuma citar um trecho só no fim da lista inteira.

## Alternativas consideradas
Protótipo com `eval/lists.jsonl` (20 perguntas, 89 itens), `qwen2.5:7b` numa RTX 3060, uma resposta por pergunta:

| Forma | Itens certos | Faltantes | Respostas com item errado | Segundos | Tokens de entrada |
|---|---|---|---|---|---|
| 4 trechos (antes) | 55 | 34 | 1 | 1,8 | 790 |
| 12 trechos | 56 | 33 | 3 | 2,0 | 1.100 |
| 4 trechos e os vizinhos | 68 | 21 | 1 | 1,9 | 1.150 |
| Documento inteiro (escolhida) | 82 | 7 | 1 | 1,7 | 1.340 |
| Dois documentos inteiros | 81 | 8 | 1 | 1,7 | 1.530 |
| O modelo pede buscas, como ferramenta | 56 | 33 | 1 | 1,8 | 980 |
| O modelo lista as buscas antes | 65 | 24 | 1 | 2,5 | 1.050 |

- **Ferramenta:** o modelo quase nunca a chamou. Vale medir de novo com um modelo maior.
- **Documento inteiro sempre:** sem a chamada que classifica, mas nas perguntas simples as recusas indevidas foram de 7
  para 11 em 99.
- **Reconhecer a pergunta ampla por regra fixa ou pelos scores:** em 15 perguntas novas, a regra reconheceu 3, e o
  modelo, 10 (15 depois de ajustado). A diferença entre os scores não separa os dois tipos.
- **Pedir no prompt a citação de cada item:** perdeu itens e não melhorou as citações.

## Consequências
Medido no fluxo inteiro, com a `AvaliacaoDaPesquisa` e 2 repetições por pergunta:

| | `tune` | `check` |
|---|---|---|
| Itens certos, com 4 trechos | 42 de 74 | 66 de 104 |
| Itens certos, com esta decisão | 66 de 74 | 99 de 104 |
| Desses, com a fonte na tela | 66 | 95 |
| Perguntas amplas reconhecidas | 15 de 15 | 11 de 12 |
| Perguntas simples tidas como amplas | 3 de 20 | 0 de 14 |

- Pergunta simples custa uma chamada a mais, de cerca de 80 ms na GPU. Na CPU, a do ADR-0023, de tamanho parecido,
  levou 0,5 s. Pergunta sem resposta custa ainda uma segunda tentativa.
- No `eval/dataset.jsonl`, com 2 repetições, a segunda tentativa levou de 92 para 104, em 108, as respostas tiradas
  dos documentos, todas com a fonte certa na tela. Numa rodada anterior, uma saiu errada: "posso trocar parte do meu descanso
  anual por dinheiro?" foi respondida com a regra do vale-refeição.
- Nas 168 respostas a perguntas sem resposta nos documentos, as tiradas deles foram de 10 para 12. As duas a mais são
  da mesma pergunta, "quantos dias de férias eu ganho por ano?", e dizem que o número não consta.
- "Quais benefícios a empresa possui?" traz os nove do manual e mais o seguro-viagem, que está na política de viagens.
- Pergunta que cruza muitos documentos ("o que tem prazo de trinta dias?") continua incompleta, e sem aviso: ele só
  aparece quando um limite corta o documento principal.
- Documento com mais de 12 trechos não é lido inteiro. Subir `RAG_MAX_CHUNKS` pede uma janela maior no Ollama.

## Como validar
`AvaliacaoDaPesquisa`, ao trocar o `CHAT_MODEL`, a busca, a divisão em trechos ou as instruções de `LiteLlmAlcance`, e
`AvaliacaoSemResposta#fluxo`, para as perguntas sem resposta (o CLAUDE.md diz como).
