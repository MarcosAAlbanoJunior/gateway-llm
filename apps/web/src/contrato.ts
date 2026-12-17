/**
 * Evento final do POST /chat (docs/SPEC.md §5.3). O ai-core fixa este JSON em testes de contrato
 * (services/ai-core/src/test/resources/contrato/evento-final-*.json); este tipo o espelha (ADR-0013).
 * Com answeredWithoutModel, nenhum modelo respondeu: model vem vazio e usage zerado.
 */
export interface EventoFinal {
  traceId: string;
  model: string;
  promptVersion: string;
  usage: { inputTokens: number; outputTokens: number };
  /** Só os trechos citados, na ordem dos números da resposta: o primeiro é o [1] (ADR-0025). */
  sources: Fonte[];
  answeredWithoutModel: boolean;
  servedFromCache: boolean;
  /** Um limite da pesquisa impediu de ler inteiro o documento de que a resposta precisava (ADR-0026). */
  incomplete: boolean;
  /** Assunto da conversa posto na pergunta para entendê-la; nulo se ela foi usada como veio (ADR-0021). */
  subject: string | null;
  origin: Origem;
}

const ORIGENS = ['documents', 'general', 'conversation', 'not_found'] as const;

/** De onde veio a resposta (ADR-0023). */
export type Origem = (typeof ORIGENS)[number];

/** Troca anterior da conversa, no pedido do POST /chat. */
export interface TrocaAnterior {
  question: string;
  answer: string;
  /** Origem da resposta, do evento final dela. Uma resposta sobre a empresa não vai para a geral. */
  origin: Origem;
}

/** Limites da conversa no pedido; o ai-core recusa o que passa deles (ChatController). */
export const MAXIMO_DE_TROCAS = 3;
export const MAXIMO_POR_PERGUNTA = 500;
export const MAXIMO_POR_RESPOSTA = 2000;

/** Trecho de documento que sustenta a resposta. */
export interface Fonte {
  documentId: string;
  title: string;
  chunkIndex: number;
  score: number;
  excerpt: string;
}

type Tipo = 'string' | 'number' | 'boolean';

function campo(objeto: Record<string, unknown>, nome: string, tipo: Tipo, onde = ''): void {
  if (typeof objeto[nome] !== tipo) {
    throw new Error(`evento final inválido: ${onde}${nome} deveria ser ${tipo}`);
  }
}

function objeto(valor: unknown, onde: string): Record<string, unknown> {
  if (typeof valor !== 'object' || valor === null || Array.isArray(valor)) {
    throw new Error(`evento final inválido: ${onde} deveria ser objeto`);
  }
  return valor as Record<string, unknown>;
}

/** Lê o `data` do evento `final`, conferindo cada campo do contrato. */
export function decodificarEventoFinal(dados: string): EventoFinal {
  const e = objeto(JSON.parse(dados), 'evento');
  campo(e, 'traceId', 'string');
  campo(e, 'model', 'string');
  campo(e, 'promptVersion', 'string');
  const usage = objeto(e.usage, 'usage');
  campo(usage, 'inputTokens', 'number', 'usage.');
  campo(usage, 'outputTokens', 'number', 'usage.');
  if (!Array.isArray(e.sources)) throw new Error('evento final inválido: sources deveria ser lista');
  e.sources.forEach((s, i) => {
    const fonte = objeto(s, `sources[${i}]`);
    campo(fonte, 'documentId', 'string', `sources[${i}].`);
    campo(fonte, 'title', 'string', `sources[${i}].`);
    campo(fonte, 'chunkIndex', 'number', `sources[${i}].`);
    campo(fonte, 'score', 'number', `sources[${i}].`);
    campo(fonte, 'excerpt', 'string', `sources[${i}].`);
  });
  campo(e, 'answeredWithoutModel', 'boolean');
  campo(e, 'servedFromCache', 'boolean');
  campo(e, 'incomplete', 'boolean');
  if (e.subject !== null) campo(e, 'subject', 'string');
  if (!ORIGENS.some((o) => o === e.origin)) {
    throw new Error(`evento final inválido: origin deveria ser ${ORIGENS.join(', ')}`);
  }
  return e as unknown as EventoFinal;
}
