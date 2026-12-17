import { conferir } from './api.ts';
import { decodificarEventoFinal, MAXIMO_DE_TROCAS, MAXIMO_POR_PERGUNTA, MAXIMO_POR_RESPOSTA, type EventoFinal, type TrocaAnterior } from './contrato.ts';
import { lerEventos } from './sse.ts';

/**
 * Corta no fim de uma palavra e tira o número que sobrar no fim: metade de um CPF ou de um telefone
 * passaria pelo mascaramento do ai-core. Sem onde cortar, fica "…", para a troca não sumir da conversa.
 */
function cortar(texto: string, maximo: number): string {
  const limpo = texto.trim();
  if (limpo.length <= maximo) return limpo;
  const inicio = limpo.slice(0, maximo + 1);
  const fim = inicio.search(/\s\S*$/);
  return inicio.slice(0, Math.max(fim, 0)).replace(/[\d\s()+.-]+$/, '') || '…';
}

/** As últimas trocas da conversa, dentro dos limites do contrato. */
export function conversaRecente(trocas: TrocaAnterior[]): TrocaAnterior[] {
  return trocas
    .filter((t) => t.answer.trim())
    .slice(-MAXIMO_DE_TROCAS)
    .map((t) => ({ question: cortar(t.question, MAXIMO_POR_PERGUNTA), answer: cortar(t.answer, MAXIMO_POR_RESPOSTA), origin: t.origin }));
}

/**
 * Pergunta ao BFF, entrega cada trecho da resposta conforme chega e devolve o evento final. O
 * cookie de sessão vai sozinho (mesma origem); o front nunca toca em token (ADR-0008). Um stream
 * que termina sem evento final é erro; 401 lança SemSessao.
 */
export async function perguntar(
  pergunta: string,
  anteriores: TrocaAnterior[],
  aoReceberTrecho: (texto: string) => void,
): Promise<EventoFinal> {
  const history = conversaRecente(anteriores);
  const resposta = await fetch('/api/chat', {
    method: 'POST',
    headers: { 'content-type': 'application/json', accept: 'text/event-stream' },
    body: JSON.stringify(history.length > 0 ? { question: pergunta, history } : { question: pergunta }),
  });
  const corpo = conferir(resposta).body;
  if (!corpo) throw new Error('a resposta veio sem corpo');
  for await (const evento of lerEventos(corpo)) {
    if (evento.nome === 'delta') {
      aoReceberTrecho((JSON.parse(evento.dados) as { text: string }).text);
    } else if (evento.nome === 'final') {
      return decodificarEventoFinal(evento.dados);
    }
  }
  throw new Error('a resposta terminou sem o evento final');
}
