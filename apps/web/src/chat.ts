import { lerEventos } from './sse.ts';

/**
 * Pergunta ao BFF e entrega cada trecho da resposta conforme chega. O cookie de sessão vai sozinho
 * (mesma origem); o front nunca toca em token (ADR-0008).
 */
export async function perguntar(pergunta: string, aoReceberTrecho: (texto: string) => void): Promise<void> {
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
    }
  }
}
