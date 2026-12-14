/** Um evento de um stream text/event-stream. */
export interface EventoSse {
  nome: string;
  dados: string;
}

/** Lê um corpo text/event-stream evento a evento, conforme os bytes chegam. */
export async function* lerEventos(corpo: ReadableStream<Uint8Array>): AsyncGenerator<EventoSse> {
  const decodificador = new TextDecoder();
  const leitor = corpo.getReader();
  let pendente = '';
  try {
    for (let r = await leitor.read(); !r.done; r = await leitor.read()) {
      pendente += decodificador.decode(r.value, { stream: true }).replace(/\r\n?/g, '\n');
      let fim: number;
      while ((fim = pendente.indexOf('\n\n')) >= 0) {
        const evento = interpretar(pendente.slice(0, fim));
        pendente = pendente.slice(fim + 2);
        if (evento) yield evento;
      }
    }
  } finally {
    leitor.releaseLock();
  }
}

function interpretar(bloco: string): EventoSse | undefined {
  let nome = 'message';
  const dados: string[] = [];
  for (const linha of bloco.split('\n')) {
    const separador = linha.indexOf(':');
    if (separador <= 0) continue;
    const campo = linha.slice(0, separador);
    const valor = linha.slice(separador + 1).replace(/^ /, '');
    if (campo === 'event') nome = valor;
    else if (campo === 'data') dados.push(valor);
  }
  return dados.length ? { nome, dados: dados.join('\n') } : undefined;
}
