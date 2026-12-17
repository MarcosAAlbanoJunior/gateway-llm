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
  sources: Fonte[];
  answeredWithoutModel: boolean;
  servedFromCache: boolean;
  /** Assunto da conversa posto na pergunta para entendê-la; nulo se ela foi usada como veio (ADR-0021). */
  subject: string | null;
}

/** Troca anterior da conversa, no pedido do POST /chat. */
export interface TrocaAnterior {
  question: string;
  answer: string;
}

/** Limites da conversa no pedido; o ai-core recusa o que passa deles (ChatController). */
export const MAXIMO_DE_TROCAS = 3;
export const MAXIMO_POR_TEXTO = 500;

/** Trecho de documento usado na resposta. */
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
  if (e.subject !== null) campo(e, 'subject', 'string');
  return e as unknown as EventoFinal;
}
