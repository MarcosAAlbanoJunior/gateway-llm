import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import App from './App.tsx';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const FINAL = `event:final\ndata:${JSON.stringify({
  traceId: 'a'.repeat(32), model: 'chat', promptVersion: 'rag-v1', usage: { inputTokens: 1, outputTokens: 2 },
  sources: [], answeredWithoutModel: false, servedFromCache: false,
})}\n\n`;

/** Resposta SSE cujos pedaços só saem quando o teste chama liberar(). */
function respostaControlada() {
  const codificador = new TextEncoder();
  let controle!: ReadableStreamDefaultController<Uint8Array>;
  const corpo = new ReadableStream<Uint8Array>({ start: (c) => void (controle = c) });
  return {
    resposta: new Response(corpo, { status: 200, headers: { 'content-type': 'text/event-stream' } }),
    liberar: (texto: string) => controle.enqueue(codificador.encode(texto)),
    falhar: () => controle.error(new Error('conexão caiu')),
    fechar: () => controle.close(),
  };
}

const json = (corpo: unknown, status = 200) =>
  new Response(JSON.stringify(corpo), { status, headers: { 'content-type': 'application/json' } });

/** fetch falso: /api/me responde o usuário; cada POST /api/chat consome a próxima resposta da fila. */
function fetchFalso(...respostasDoChat: Response[]) {
  const fila = [...respostasDoChat];
  const falso = vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/me') return json({ nome: 'analista', perfil: 'analista', grupos: ['publico', 'analistas'] });
    if (url === '/api/auth/logout' && init?.method === 'POST') return json({ redirectTo: 'http://kc/logout' });
    if (url === '/api/chat') return fila.shift() ?? json({ error: 'sem resposta' }, 500);
    throw new Error(`fetch inesperado: ${url}`);
  });
  vi.stubGlobal('fetch', falso);
  return falso;
}

async function renderizar() {
  const navegar = vi.fn();
  render(<App navegar={navegar} />);
  await screen.findByText(/analista/);
  return navegar;
}

function perguntar(texto: string) {
  fireEvent.change(screen.getByLabelText('Pergunta'), { target: { value: texto } });
  fireEvent.click(screen.getByRole('button', { name: 'Perguntar' }));
}

function finalCom(fontes: unknown[]) {
  return `event:final\ndata:${JSON.stringify({
    traceId: 'a'.repeat(32), model: 'chat', promptVersion: 'rag-v1', usage: { inputTokens: 1, outputTokens: 2 },
    sources: fontes, answeredWithoutModel: false, servedFromCache: false,
  })}\n\n`;
}

describe('tela de chat', () => {
  it('mostra abaixo da resposta o painel de fontes com título, trecho, score e excerto', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('qual a meta?');
    sse.liberar('event:delta\ndata:{"text":"A meta é 12% [1]."}\n\n');
    sse.liberar(finalCom([
      { documentId: 'd1', title: 'Bônus 2027', chunkIndex: 0, score: 0.8734, excerpt: 'Meta de bônus 2027: 12%.' },
      { documentId: 'd2', title: 'PIX', chunkIndex: 3, score: 0.5, excerpt: 'Limite do PIX noturno.' },
    ]));
    sse.fechar();

    const fontes = await screen.findByRole('list', { name: 'Fontes' });
    const [primeira, segunda] = within(fontes).getAllByRole('listitem');
    expect(within(primeira!).getByText('Bônus 2027')).toBeDefined();
    expect(within(primeira!).getByText('trecho 0')).toBeDefined();
    expect(within(primeira!).getByText('0.87')).toBeDefined();
    expect(within(primeira!).getByText('Meta de bônus 2027: 12%.')).toBeDefined();
    expect(within(segunda!).getByText('trecho 3')).toBeDefined();
    expect(within(segunda!).getByText('0.50')).toBeDefined();
  });

  it('o excerto começa recolhido e expande ao clicar', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('qual a meta?');
    sse.liberar(finalCom([
      { documentId: 'd1', title: 'Bônus 2027', chunkIndex: 0, score: 0.9, excerpt: 'Meta de bônus 2027: 12%.' },
      { documentId: 'd2', title: 'PIX', chunkIndex: 1, score: 0.8, excerpt: 'Limite do PIX noturno.' },
    ]));
    sse.fechar();

    const [excerto, outro] = await screen.findAllByRole('button', { name: /^Meta de bônus|^Limite do PIX/ });
    expect(excerto!.getAttribute('aria-expanded')).toBe('false');
    expect(excerto!.className).toContain('recolhido');

    fireEvent.click(excerto!);

    expect(excerto!.getAttribute('aria-expanded')).toBe('true');
    expect(excerto!.className).not.toContain('recolhido');
    expect(outro!.getAttribute('aria-expanded')).toBe('false');
  });

  it('indica quando a resposta veio sem consulta ao modelo', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('qual o bônus dos gestores?');
    sse.liberar('event:delta\ndata:{"text":"Não encontrei informação sobre isso nos documentos."}\n\n');
    sse.liberar(`event:final\ndata:${JSON.stringify({
      traceId: 'a'.repeat(32), model: '', promptVersion: 'rag-v1', usage: { inputTokens: 0, outputTokens: 0 },
      sources: [], answeredWithoutModel: true, servedFromCache: false,
    })}\n\n`);
    sse.fechar();

    expect(await screen.findByText(/sem consulta ao modelo/i)).toBeDefined();
    expect(screen.queryByRole('list', { name: 'Fontes' })).toBeNull();
  });

  it('não mostra fontes quando a resposta vem sem fontes', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('oi');
    sse.liberar('event:delta\ndata:{"text":"Olá"}\n\n');
    sse.liberar(FINAL);
    sse.fechar();

    expect(await screen.findByText('Olá')).toBeDefined();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Perguntar' })).toHaveProperty('disabled', false));
    expect(screen.queryByRole('list', { name: 'Fontes' })).toBeNull();
    expect(screen.queryByText(/sem consulta ao modelo/i)).toBeNull();
  });

  it('mostra a resposta crescendo conforme os deltas chegam', async () => {
    const sse = respostaControlada();
    const falso = fetchFalso(sse.resposta);
    await renderizar();

    perguntar('qual o limite?');
    sse.liberar('event:delta\ndata:{"text":"O limite"}\n\n');
    expect(await screen.findByText('O limite')).toBeDefined();
    sse.liberar('event:delta\ndata:{"text":" é 100."}\n\n');
    sse.liberar(FINAL);
    sse.fechar();
    expect(await screen.findByText('O limite é 100.')).toBeDefined();

    expect(falso).toHaveBeenCalledWith('/api/chat', expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({ question: 'qual o limite?' }),
    }));
  });

  it('mantém o histórico das perguntas e respostas em ordem', async () => {
    const primeira = respostaControlada();
    const segunda = respostaControlada();
    fetchFalso(primeira.resposta, segunda.resposta);
    await renderizar();

    perguntar('pergunta 1');
    primeira.liberar('event:delta\ndata:{"text":"resposta 1"}\n\n' + FINAL);
    primeira.fechar();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Perguntar' })).toHaveProperty('disabled', false));
    perguntar('pergunta 2');
    segunda.liberar('event:delta\ndata:{"text":"resposta 2"}\n\n' + FINAL);
    segunda.fechar();
    await screen.findByText('resposta 2');

    const textos = screen.getAllByRole('listitem').map((item) => item.textContent);
    expect(textos).toEqual([
      expect.stringMatching(/pergunta 1.*resposta 1/),
      expect.stringMatching(/pergunta 2.*resposta 2/),
    ]);
  });

  it('desabilita o envio enquanto a resposta chega e reabilita no evento final', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();
    const botao = screen.getByRole('button', { name: 'Perguntar' });

    perguntar('oi');
    await waitFor(() => expect(botao).toHaveProperty('disabled', true));
    sse.liberar('event:delta\ndata:{"text":"olá"}\n\n');
    await screen.findByText('olá');
    expect(botao).toHaveProperty('disabled', true);
    sse.liberar(FINAL);
    sse.fechar();

    await waitFor(() => expect(botao).toHaveProperty('disabled', false));
  });

  it('mostra erro na resposta quando o stream termina sem evento final, e deixa perguntar de novo', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('oi');
    sse.liberar('event:delta\ndata:{"text":"meia resp"}\n\n');
    await screen.findByText('meia resp');
    sse.fechar();

    const item = (await screen.findByRole('alert')).closest('li')!;
    expect(within(item).getByText(/oi/)).toBeDefined();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Perguntar' })).toHaveProperty('disabled', false));
  });

  it('mostra erro quando a conexão cai no meio da resposta', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('oi');
    sse.falhar();

    expect(await screen.findByRole('alert')).toBeDefined();
  });

  it('manda para o login do BFF quando /api/me responde 401', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => json({ error: 'sem_sessao' }, 401)));
    const navegar = vi.fn();

    render(<App navegar={navegar} />);

    await waitFor(() => expect(navegar).toHaveBeenCalledWith('/api/auth/login'));
  });

  it('manda para o login do BFF quando o chat responde 401', async () => {
    fetchFalso(json({ error: 'sem_sessao' }, 401));
    const navegar = await renderizar();

    perguntar('oi');

    await waitFor(() => expect(navegar).toHaveBeenCalledWith('/api/auth/login'));
  });

  it('mostra o usuário logado e sai pelo end-session do Keycloak', async () => {
    const falso = fetchFalso();
    const navegar = await renderizar();

    expect(screen.getByText('analista (analista)')).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: 'Sair' }));

    await waitFor(() => expect(navegar).toHaveBeenCalledWith('http://kc/logout'));
    expect(falso).toHaveBeenCalledWith('/api/auth/logout', expect.objectContaining({ method: 'POST' }));
  });

  it('abre a tela de upload com os grupos do /api/me e volta ao chat sem perder a conversa', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    const navegar = await renderizar();
    perguntar('oi');
    sse.liberar('event:delta\ndata:{"text":"Olá"}\n\n');
    sse.liberar(FINAL);
    sse.fechar();
    await screen.findByText('Olá');

    fireEvent.click(screen.getByRole('button', { name: 'Enviar documento' }));

    const opcoes = within(screen.getByLabelText('Grupo de acesso')).getAllByRole('option');
    expect(opcoes.map((o) => (o as HTMLOptionElement).value)).toEqual(['publico', 'analistas']);
    expect(screen.queryByLabelText('Pergunta')).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Voltar ao chat' }));

    expect(screen.getByText('Olá')).toBeDefined();
    expect(screen.queryByLabelText('Grupo de acesso')).toBeNull();
    expect(navegar).not.toHaveBeenCalled();
  });

  it('sem /api/me (ai-core fora do ar), mostra o erro e ainda deixa sair', async () => {
    const falso = vi.fn(async (url: string, init?: RequestInit) => {
      if (url === '/api/me') return json({ error: 'ai_core_indisponivel' }, 502);
      if (url === '/api/auth/logout' && init?.method === 'POST') return json({ redirectTo: 'http://kc/logout' });
      throw new Error(`fetch inesperado: ${url}`);
    });
    vi.stubGlobal('fetch', falso);
    const navegar = vi.fn();
    render(<App navegar={navegar} />);

    expect((await screen.findByRole('alert')).textContent).toMatch(/não deu para carregar o seu perfil/i);
    expect(screen.queryByRole('button', { name: 'Enviar documento' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Sair' }));

    await waitFor(() => expect(navegar).toHaveBeenCalledWith('http://kc/logout'));
  });
});
