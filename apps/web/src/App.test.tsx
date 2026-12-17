import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import App from './App.tsx';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  localStorage.clear();
});

const FINAL = `event:final\ndata:${JSON.stringify({
  traceId: 'a'.repeat(32), model: 'chat', promptVersion: 'rag-v1', usage: { inputTokens: 1, outputTokens: 2 },
  sources: [], answeredWithoutModel: false, servedFromCache: false, incomplete: false, subject: null, origin: 'conversation',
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
    sources: fontes, answeredWithoutModel: false, servedFromCache: false, incomplete: false, subject: null, origin: 'documents',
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
    expect(screen.getByText('Com base nos documentos')).toBeDefined();
    expect(within(primeira!).getByText('[1]')).toBeDefined();
    expect(within(segunda!).getByText('[2]')).toBeDefined();
    expect(within(primeira!).getByText('Bônus 2027')).toBeDefined();
    expect(within(primeira!).getByText('trecho 0')).toBeDefined();
    expect(within(primeira!).getByText('0.87')).toBeDefined();
    expect(within(primeira!).getByText('Meta de bônus 2027: 12%.')).toBeDefined();
    expect(within(segunda!).getByText('trecho 3')).toBeDefined();
    expect(within(segunda!).getByText('0.50')).toBeDefined();
  });

  it('avisa quando a resposta pode estar incompleta', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('quais as regras?');
    sse.liberar('event:delta\ndata:{"text":"São três [1]."}\n\n');
    sse.liberar(finalCom([{ documentId: 'd1', title: 'Normas', chunkIndex: 0, score: 0.9, excerpt: 'Regra.' }])
      .replace('"incomplete":false', '"incomplete":true'));
    sse.fechar();

    expect(await screen.findByText(/pode estar incompleta/)).toBeDefined();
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

  it('manda confirmar com o RH quando os documentos não respondem', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('qual o bônus dos gestores?');
    sse.liberar('event:delta\ndata:{"text":"É um valor pago por resultado."}\n\n');
    sse.liberar(`event:final\ndata:${JSON.stringify({
      traceId: 'a'.repeat(32), model: '', promptVersion: 'rag-v1', usage: { inputTokens: 0, outputTokens: 0 },
      sources: [], answeredWithoutModel: true, servedFromCache: false, incomplete: false, subject: null, origin: 'not_found',
    })}\n\n`);
    sse.fechar();

    expect(await screen.findByText('Não encontrei isso nos documentos. Confirme com o RH.')).toBeDefined();
    expect(screen.queryByRole('list', { name: 'Fontes' })).toBeNull();
  });

  it('avisa que a resposta geral não é regra da empresa', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('o que é juro composto?');
    sse.liberar('event:delta\ndata:{"text":"É o juro sobre juro."}\n\n');
    sse.liberar(FINAL.replace('"origin":"conversation"', '"origin":"general"'));
    sse.fechar();

    expect(await screen.findByText('Conhecimento geral, não é regra da empresa.')).toBeDefined();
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
    expect(screen.queryByText(/confirme com o RH/i)).toBeNull();
    expect(screen.queryByText(/conhecimento geral/i)).toBeNull();
    expect(screen.queryByText(/com base nos documentos/i)).toBeNull();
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

  /** Pergunta, responde e espera a tela liberar a próxima pergunta. */
  async function trocar(sse: ReturnType<typeof respostaControlada>, pergunta: string, resposta: string) {
    perguntar(pergunta);
    sse.liberar(`event:delta\ndata:${JSON.stringify({ text: resposta })}\n\n${FINAL}`);
    sse.fechar();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Perguntar' })).toHaveProperty('disabled', false));
  }

  const corposDoChat = (falso: ReturnType<typeof fetchFalso>) =>
    falso.mock.calls.filter(([url]) => url === '/api/chat').map(([, init]) => JSON.parse(String(init?.body)));

  it('manda com a pergunta as três últimas trocas respondidas, sem as que deram erro', async () => {
    const respostas = Array.from({ length: 6 }, respostaControlada);
    const falso = fetchFalso(...respostas.map((r) => r.resposta));
    await renderizar();

    await trocar(respostas[0]!, 'p1', 'r1');
    await trocar(respostas[1]!, 'p2', 'r2');
    perguntar('com erro');
    respostas[2]!.falhar();
    await screen.findByRole('alert');
    await trocar(respostas[3]!, 'p3', 'r3');
    await trocar(respostas[4]!, 'p4', 'r4');
    await trocar(respostas[5]!, 'p5', 'r5');

    expect(corposDoChat(falso).at(-1)).toEqual({
      question: 'p5',
      history: [{ question: 'p2', answer: 'r2', origin: 'conversation' }, { question: 'p3', answer: 'r3', origin: 'conversation' }, { question: 'p4', answer: 'r4', origin: 'conversation' }],
    });
  });

  it('corta os textos longos da conversa numa palavra inteira, dentro do limite do contrato', async () => {
    const primeira = respostaControlada();
    const segunda = respostaControlada();
    const falso = fetchFalso(primeira.resposta, segunda.resposta);
    await renderizar();

    await trocar(primeira, 'p1', `${'a'.repeat(1990)} 123.456.789-09`);
    await trocar(segunda, 'p2', 'r2');

    expect(corposDoChat(falso).at(-1).history).toEqual([{ question: 'p1', answer: 'a'.repeat(1990), origin: 'conversation' }]);
  });

  it('o corte não deixa metade de um telefone no fim do texto', async () => {
    const primeira = respostaControlada();
    const segunda = respostaControlada();
    const falso = fetchFalso(primeira.resposta, segunda.resposta);
    await renderizar();

    await trocar(primeira, 'p1', `${'a'.repeat(1980)} ligue +55 11 98765 4321`);
    await trocar(segunda, 'p2', 'r2');

    expect(corposDoChat(falso).at(-1).history[0].answer).toBe(`${'a'.repeat(1980)} ligue`);
  });

  it('a última troca não some da conversa quando o texto dela não pode ser cortado', async () => {
    const primeira = respostaControlada();
    const segunda = respostaControlada();
    const terceira = respostaControlada();
    const falso = fetchFalso(primeira.resposta, segunda.resposta, terceira.resposta);
    await renderizar();

    await trocar(primeira, 'férias?', 'r1');
    await trocar(segunda, 'x'.repeat(600), 'r2');
    await trocar(terceira, 'p3', 'r3');

    expect(corposDoChat(falso).at(-1).history).toEqual([
      { question: 'férias?', answer: 'r1', origin: 'conversation' },
      { question: '…', answer: 'r2', origin: 'conversation' },
    ]);
  });

  it('manda a pergunta anterior com o assunto com que ela foi entendida', async () => {
    const primeira = respostaControlada();
    const segunda = respostaControlada();
    const falso = fetchFalso(primeira.resposta, segunda.resposta);
    await renderizar();

    perguntar('e qual o valor?');
    primeira.liberar('event:delta\ndata:{"text":"R$ 650"}\n\n' + FINAL.replace('"subject":null', '"subject":"auxílio-creche"'));
    primeira.fechar();
    await screen.findByText(/Entendi que é sobre/);
    await trocar(segunda, 'até que idade?', 'r2');

    expect(corposDoChat(falso).at(-1).history).toEqual([{ question: 'auxílio-creche: e qual o valor?', answer: 'R$ 650', origin: 'conversation' }]);
  });

  it('mostra o assunto com que a pergunta foi entendida', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();

    perguntar('e qual o valor dele?');
    sse.liberar(FINAL.replace('"subject":null', '"subject":"auxílio-creche"'));
    sse.fechar();

    expect(await screen.findByText('Entendi que é sobre: auxílio-creche')).toBeDefined();
  });

  it('sair limpa a conversa', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    const navegar = await renderizar();
    await trocar(sse, 'p1', 'r1');

    fireEvent.click(screen.getByRole('button', { name: 'Sair' }));

    await waitFor(() => expect(navegar).toHaveBeenCalledWith('http://kc/logout'));
    expect(screen.queryByText('r1')).toBeNull();
  });

  it('sair em outra aba também limpa a conversa desta', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta);
    await renderizar();
    await trocar(sse, 'p1', 'r1');

    window.dispatchEvent(new StorageEvent('storage', { key: 'gateway-llm:saida', newValue: '1' }));

    await waitFor(() => expect(screen.queryByText('r1')).toBeNull());
  });

  it('a sessão encerrada limpa a conversa', async () => {
    const sse = respostaControlada();
    fetchFalso(sse.resposta, json({ error: 'sem_sessao' }, 401));
    const navegar = await renderizar();
    await trocar(sse, 'p1', 'r1');

    perguntar('p2');

    await waitFor(() => expect(navegar).toHaveBeenCalledWith('/api/auth/login'));
    expect(screen.queryByText('r1')).toBeNull();
    expect(localStorage.getItem('gateway-llm:saida'), 'as outras abas precisam saber').not.toBeNull();
  });

  it('a sessão encerrada durante um upload também limpa a conversa', async () => {
    const sse = respostaControlada();
    const falso = fetchFalso(sse.resposta);
    const navegar = await renderizar();
    await trocar(sse, 'p1', 'r1');
    falso.mockImplementation(async () => json({ error: 'sem_sessao' }, 401));

    fireEvent.click(screen.getByRole('button', { name: 'Enviar documento' }));
    fireEvent.change(screen.getByLabelText(/Arquivo/), { target: { files: [new File(['x'], 'a.txt')] } });
    fireEvent.submit(screen.getByLabelText(/Arquivo/).closest('form')!);
    await waitFor(() => expect(navegar).toHaveBeenCalledWith('/api/auth/login'));
    fireEvent.click(screen.getByRole('button', { name: 'Voltar ao chat' }));

    expect(screen.queryByText('r1')).toBeNull();
  });

  it('sai mesmo quando o navegador bloqueia o localStorage', async () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('bloqueado');
    });
    fetchFalso();
    const navegar = await renderizar();

    fireEvent.click(screen.getByRole('button', { name: 'Sair' }));

    await waitFor(() => expect(navegar).toHaveBeenCalledWith('http://kc/logout'));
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
