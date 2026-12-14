import { decodificarEventoFinal, type EventoFinal } from './contrato.ts';
import { lerEventos } from './sse.ts';

/**
 * Pergunta ao BFF, entrega cada trecho da resposta conforme chega e devolve o evento final. O
 * cookie de sessão vai sozinho (mesma origem); o front nunca toca em token (ADR-0008). Um stream
 * que termina sem evento final é erro.
 */
export async function perguntar(pergunta: string, aoReceberTrecho: (texto: string) => void): Promise<EventoFinal> {
  const resposta = await fetch('/api/chat', {
    method: 'POST',
    headers: { 'content-type': 'application/json', accept: 'text/event-stream' },
    body: JSON.stringify({ question: pergunta }),
  });
  if (!resposta.ok || !resposta.body) {
    throw new Error(`chat respondeu ${resposta.status}`);
  }
  for await (const evento of lerEventos(resposta.body)) {
    if (evento.nome === 'delta') {
      aoReceberTrecho((JSON.parse(evento.dados) as { text: string }).text);
    } else if (evento.nome === 'final') {
      return decodificarEventoFinal(evento.dados);
    }
  }
  throw new Error('a resposta terminou sem o evento final');
}
