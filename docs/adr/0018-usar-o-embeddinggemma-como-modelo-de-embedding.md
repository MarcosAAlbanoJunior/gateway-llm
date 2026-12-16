---
id: ADR-0018
title: Usar o embeddinggemma como modelo de embedding
status: Aceito
date: 2026-12-15
summary: O embeddinggemma, com os prefixos que o autor recomenda, acha o trecho certo entre os 4 em todas as 54 perguntas do dataset, contra 72% do nomic-embed-text; cada trecho guarda o modelo e o prefixo que geraram o vetor, e a busca só vê os que estão em uso.
modules: [ai-core, infra]
---

# 0018. Usar o embeddinggemma como modelo de embedding

## Contexto
Com a divisão por estrutura (ADR-0017), restavam dois problemas na busca com o `nomic-embed-text`, que não é
multilíngue: perguntas com palavras diferentes das do documento falhavam ("comida" e "alimentação"), e
quase toda pergunta sem resposta passava do score mínimo.

O dataset de `eval/` ganhou 20 perguntas com sinônimos, escritas antes de medir os candidatos. São 66: 54 com
resposta, 22 delas com sinônimos, e 12 sem. Todos os modelos foram medidos pelo LiteLLM, com o Ollama local,
a mesma divisão (estrutura, teto de 200 tokens) e o prefixo ou a instrução que o autor recomenda:

| Modelo | Dimensões | Download | Recall@1 | Recall@4 | MRR | Sinônimos no top-4 | Separação | Corte sem perda | Sem resposta que passam | Embeddings dos 41 trechos |
|---|---|---|---|---|---|---|---|---|---|---|
| `nomic-embed-text` | 768 | 274 MB | 0,63 | 0,72 | 0,68 | 9 de 22 | 0,782 | 0,58 | 10 de 12 | 3,1 s |
| `bge-m3` | 1024 | 1,2 GB | 0,83 | 0,98 | 0,91 | 22 de 22 | 0,938 | 0,39 | 7 de 12 | 4,7 s |
| `qwen3-embedding:0.6b`, com instrução | 1024 | 639 MB | 0,83 | 1,00 | 0,90 | 22 de 22 | 0,941 | 0,36 | 4 de 12 | 6,8 s |
| `embeddinggemma`, sem prefixos | 768 | 622 MB | 0,83 | 1,00 | 0,91 | 22 de 22 | 0,938 | 0,29 | 9 de 12 | 3,3 s |
| **`embeddinggemma`, com prefixos** | 768 | 622 MB | **0,89** | **1,00** | **0,94** | 22 de 22 | **0,985** | 0,33 | **4 de 12** | 3,3 s |

Separação é a chance de uma pergunta com resposta ter score maior que uma sem. Corte sem perda é o maior score
mínimo, em passos de 0,01, que mantém todos os acertos do top-4 daquele modelo.

## Decisão
O modelo de embedding padrão é o `embeddinggemma`, com os prefixos de busca do autor.

- Os prefixos ficam no `.env`, ao lado do `EMBEDDING_MODEL`: `EMBEDDING_QUERY_PREFIX` na pergunta e
  `EMBEDDING_DOCUMENT_PREFIX` em cada trecho. O adapter os põe só no texto enviado ao modelo; o trecho gravado
  não muda. O ai-core não sobe se faltar uma das variáveis, porque sem o prefixo a busca piora sem dar erro.
- O score mínimo (ADR-0006) passa de 0,58 para 0,33. A faixa de scores é própria de cada modelo, então ele
  também vai para o `.env`, em `RAG_MIN_SCORE`.
- Cada trecho guarda em `embedding_model` o modelo e o prefixo de trecho que geraram o vetor, e a busca filtra
  por essa etiqueta. A migração V3 etiqueta os trechos antigos como `nomic-embed-text`, o padrão até aqui. Os dois modelos têm 768
  dimensões, então a coluna aceitaria misturar vetores que não são comparáveis.

A divisão do ADR-0017 continua a melhor com o modelo novo:

| Divisão, com o `embeddinggemma` | Recall@1 | Recall@4 | Separação | Contexto (caracteres) |
|---|---|---|---|---|
| Tokens 500/50 | 0,87 | 1,00 | 0,914 | 5928 |
| **Estrutura, teto 200** | **0,89** | 1,00 | **0,985** | 1457 |
| Semântica, percentil 70 | 0,87 | 1,00 | 0,978 | 1209 |

A diferença no primeiro lugar deixou de ser grande: é de uma pergunta. O que sustenta a escolha é mandar ao
modelo um quarto do texto do corte fixo, separar melhor e não gastar um embedding por frase, como a semântica.

## Alternativas consideradas
- **`bge-m3`:** licença MIT e nenhum prefixo. Fica atrás no primeiro lugar (3 perguntas) e deixa passar mais
  perguntas sem resposta. É o dobro do download e pede migração da coluna para 1024 dimensões.
- **`qwen3-embedding:0.6b`:** licença Apache 2.0, e também acerta tudo no top-4. Fica 3 perguntas atrás no
  primeiro lugar, leva o dobro do tempo e pede a mesma migração. É a alternativa se a licença do Gemma incomodar.
- **`embeddinggemma` sem prefixos:** dispensa as duas variáveis, mas deixa passar 9 das 12 perguntas sem resposta.
- **Apagar os trechos antigos numa migração**, em vez de filtrar pelo modelo: resolve só esta troca e destrói
  dados na subida.

## Consequências
- Perguntas com outras palavras passam a achar o trecho certo, e menos perguntas sem resposta chegam ao modelo
  de chat. As 4 de 12 que ainda passam dependem de ele dizer que não sabe.
- Documento ingerido com outro modelo some da busca até ser reenviado. Os trechos antigos continuam na tabela;
  voltar ao modelo anterior os traz de volta.
- Trocar de modelo pede os prefixos, a dimensão e o score mínimo dele. Mudar só o prefixo do trecho também
  muda a etiqueta e exige reenviar os documentos.
- A etiqueta vem do `.env` do ai-core, e o vetor, do modelo que o LiteLLM estiver usando. Se só um dos dois for
  trocado, a etiqueta mente e a dimensão igual não acusa. Por isso os dois leem o mesmo `.env`, e o ai-core fica
  parado enquanto se mede outro modelo.
- O `embeddinggemma` é distribuído sob os termos de uso do Gemma, com restrições que uma licença aberta não tem.
  O repositório não distribui os pesos: o Ollama os baixa.

## Como validar
`AvaliacaoDaDivisao` refaz as tabelas (o CLAUDE.md diz como rodar, inclusive com outro modelo).
`PgVectorTrechosIT` garante que a busca não devolve trecho de outro modelo. O dataset é pequeno e foi escrito no
projeto: uma pergunta vale 2 pontos de recall, e o 1,00 do top-4 não quer dizer que a busca não erra.
