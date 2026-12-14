import { describe, expect, it } from 'vitest';
import { lerEventos, type EventoSse } from './sse.ts';

function streamDe(...pedacos: string[]): ReadableStream<Uint8Array> {
  const codificador = new TextEncoder();
  return new ReadableStream({
    start(controle) {
      pedacos.forEach((p) => controle.enqueue(codificador.encode(p)));
      controle.close();
    },
  });
}

async function todos(stream: ReadableStream<Uint8Array>): Promise<EventoSse[]> {
  const eventos: EventoSse[] = [];
  for await (const e of lerEventos(stream)) eventos.push(e);
  return eventos;
}

describe('lerEventos', () => {
  it('separa os eventos com nome e dados', async () => {
    const eventos = await todos(streamDe('event:delta\ndata:{"text":"Olá"}\n\nevent:done\ndata:{}\n\n'));

    expect(eventos).toEqual([
      { nome: 'delta', dados: '{"text":"Olá"}' },
      { nome: 'done', dados: '{}' },
    ]);
  });

  it('remonta um evento partido entre pedaços do stream, inclusive no meio de um caractere', async () => {
    const bytes = new TextEncoder().encode('event:delta\ndata:{"text":"ação"}\n\n');
    const meio = bytes.indexOf(0xc3) + 1;
    const stream = new ReadableStream<Uint8Array>({
      start(c) {
        c.enqueue(bytes.slice(0, meio));
        c.enqueue(bytes.slice(meio));
        c.close();
      },
    });

    expect(await todos(stream)).toEqual([{ nome: 'delta', dados: '{"text":"ação"}' }]);
  });

  it('aceita CRLF e espaço depois dos dois-pontos', async () => {
    expect(await todos(streamDe('event: delta\r\ndata: {"text":"a"}\r\n\r\n'))).toEqual([
      { nome: 'delta', dados: '{"text":"a"}' },
    ]);
  });
});
