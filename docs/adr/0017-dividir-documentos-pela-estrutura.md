---
id: ADR-0017
title: Dividir documentos pela estrutura, com teto de tokens
status: Aceito
date: 2026-12-15
summary: Cada seção vira um trecho com o título dela, com teto de 200 tokens; no dataset de avaliação, o trecho certo vem em primeiro em 82% das perguntas, contra 47% do corte fixo e no máximo 62% da divisão semântica.
modules: [ai-core]
---

# 0017. Dividir documentos pela estrutura, com teto de tokens

## Contexto
O corte fixo a cada 500 tokens, com 50 de sobreposição, ignora seções e parágrafos. Num documento
longo, um trecho mistura assuntos e às vezes começa no meio de uma palavra. O vetor dele vira uma média, e
as perguntas com resposta ficam com score parecido ao das perguntas sem relação com os documentos.

As medidas vêm de `eval/`: 6 documentos fictícios (DOCX, PDF e texto) e 46 perguntas, 12 delas sem resposta
nos documentos, com o `nomic-embed-text`. Um trecho acerta quando é do documento esperado e contém
a frase esperada inteira.

| Divisão | Trechos | Recall@1 | Recall@4 | MRR | Separação | Contexto (caracteres) |
|---|---|---|---|---|---|---|
| Tokens 500/50, com a extração antiga | 11 | 0,47 | 0,94 | 0,66 | 0,797 | 5633 |
| Tokens 500/50 | 11 | 0,50 | 0,88 | 0,68 | 0,770 | 5951 |
| Tokens 200/20 | 25 | 0,65 | 0,85 | 0,75 | 0,767 | 2573 |
| Estrutura, teto 500 | 37 | 0,74 | 0,88 | 0,80 | 0,885 | 1886 |
| Estrutura, teto 300 | 38 | 0,71 | 0,76 | 0,76 | 0,887 | 1675 |
| **Estrutura, teto 200** | 41 | **0,82** | 0,88 | **0,85** | 0,892 | 1462 |
| Estrutura, teto 120 | 49 | 0,79 | 0,85 | 0,82 | 0,902 | 1209 |
| Semântica, percentil 70 | 56 | 0,62 | 0,71 | 0,67 | 0,846 | 1150 |
| Semântica, percentil 80 | 41 | 0,56 | 0,71 | 0,64 | 0,824 | 1389 |
| Semântica, percentil 90 | 30 | 0,56 | 0,79 | 0,67 | 0,792 | 1968 |

Separação é a chance de uma pergunta com resposta ter score maior que uma sem (0,5 é sorte). Contexto é o
tamanho médio dos 4 trechos enviados ao modelo.

## Decisão
O ai-core divide pela estrutura: cada seção vira um trecho, com o título dela no começo e teto de
200 tokens. A seção maior que o teto é cortada entre parágrafos, depois entre linhas de lista ou
tabela, entre frases e, em último caso, entre palavras, e cada parte repete o título. Não há sobreposição.

- O extrator marca com `#` os títulos que o Tika identifica (DOCX com estilos de título) e separa os
  parágrafos com uma linha em branco.
- No PDF e no texto puro o título não vem marcado. O divisor o reconhece pela forma: primeira linha de
  um bloco, curta e sem pontuação no fim, que não seja passo numerado, linha de tabela, número de página
  nem começo de parágrafo quebrado em linhas. Havendo título marcado, ele não adivinha nenhum.
  Um palpite errado muda onde o texto é cortado, não o que é guardado.
- Os marcadores de navegação do PDF, que repetem os títulos sem o conteúdo, são descartados.
- O texto extraído tem limite de 10 milhões de caracteres, porque um DOCX pequeno pode render muito mais.
  Acima disso o arquivo é recusado com 422.
- O `top-k` continua 4: com 8 trechos, o recall é o mesmo. O score mínimo (ADR-0006) passa de 0,57 a
  0,58, o maior corte medido que não perde nenhum acerto do top-4. Com 0,60 já se perde 1 dos 30.
  Esse corte vale para o `nomic-embed-text`; o ADR-0018 trocou o modelo e recalibrou.

## Alternativas consideradas
- **Corte fixo por tokens:** o mais simples, e o de 500 tokens tem o maior recall@4 (0,94 com a extração
  antiga, 0,88 com a nova), porque 4 dos 11 trechos já são um terço do conjunto. Perde no primeiro
  lugar e manda ao modelo quatro vezes mais texto.
- **Semântica por embeddings**, cortando onde a distância entre frases vizinhas passa de um percentil: não
  depende de títulos, mas ficou abaixo da estrutura de 200 tokens em recall, MRR e separação, inclusive nas
  perguntas sobre a ata em texto corrido, e custa um embedding por frase na ingestão. Foi medida com teto de 300 tokens e sem
  repetir títulos; não foi testada dentro de cada seção.
- **Prefixos de tarefa do `nomic-embed-text`** (`search_query:` e `search_document:`), com a estrutura
  de 200 tokens: recall@1 de 0,74 e o mesmo recall@4. Não compensa.

## Consequências
- O modelo recebe trechos de um assunto só, e as fontes na tela começam pelo título da seção.
- Documento ingerido antes desta decisão continua com os trechos antigos. O original não é guardado
  (ADR-0015), então ele precisa ser reenviado.
- Um documento gera mais trechos e mais chamadas de embedding.
- O score continua separando mal: com o corte em 0,58, 10 das 12 perguntas sem resposta ainda chegam ao
  modelo, que precisa dizer que não sabe. O limite aqui é o modelo de embedding, que não é multilíngue.
- Perguntas com vocabulário diferente do documento seguem falhando ("comida" e "alimentação", "phishing" e
  "mensagens falsas"). É caso para um embedding multilíngue ou para a busca híbrida.
- DOCX com só parte dos títulos em estilo de título: os outros ficam como texto da seção anterior.
- PDF sem linha em branco entre os blocos perde a divisão por seção e cai no corte entre frases.

## Como validar
`AvaliacaoDaDivisao` refaz a tabela e a calibração do corte. Rode ao mudar a divisão, a extração ou o modelo de
embedding. O conjunto é pequeno e foi escrito junto com a decisão: uma pergunta vale 3 pontos de recall,
e diferenças desse tamanho não decidem nada.
