import { afterEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import App from './App.tsx';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

/** Resposta SSE cujos pedaços só saem quando o teste chama liberar(). */
function respostaControlada() {
  const codificador = new TextEncoder();
  let controle!: ReadableStreamDefaultController<Uint8Array>;
  const corpo = new ReadableStream<Uint8Array>({ start: (c) => void (controle = c) });
  return {
    resposta: new Response(corpo, { status: 200, headers: { 'content-type': 'text/event-stream' } }),
    liberar: (texto: string) => controle.enqueue(codificador.encode(texto)),
    fechar: () => controle.close(),
  };
}

it('mostra a resposta crescendo conforme os deltas chegam', async () => {
  const sse = respostaControlada();
  const fetchFalso = vi.fn().mockResolvedValue(sse.resposta);
  vi.stubGlobal('fetch', fetchFalso);
  render(<App />);

  fireEvent.change(screen.getByLabelText('Pergunta'), { target: { value: 'qual o limite?' } });
  fireEvent.click(screen.getByRole('button', { name: 'Perguntar' }));

  sse.liberar('event:delta\ndata:{"text":"O limite"}\n\n');
  expect(await screen.findByText('O limite')).toBeDefined();
  sse.liberar('event:delta\ndata:{"text":" é 100."}\n\n');
  sse.liberar(`event:final\ndata:${JSON.stringify({
    traceId: 'a'.repeat(32), model: 'chat', promptVersion: 'chat-v1', usage: { inputTokens: 1, outputTokens: 2 },
    sources: [], answeredWithoutModel: false, servedFromCache: false,
  })}\n\n`);
  sse.fechar();
  expect(await screen.findByText('O limite é 100.')).toBeDefined();

  expect(fetchFalso).toHaveBeenCalledWith('/api/chat', expect.objectContaining({
    method: 'POST',
    body: JSON.stringify({ question: 'qual o limite?' }),
  }));
});
