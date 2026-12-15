import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import Upload from './Upload.tsx';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const json = (corpo: unknown, status = 200) =>
  new Response(JSON.stringify(corpo), { status, headers: { 'content-type': 'application/json' } });

/** fetch falso para POST /api/documents; guarda o FormData enviado. */
function fetchFalso(resposta: () => Promise<Response> | Response) {
  const enviados: FormData[] = [];
  const falso = vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/documents' && init?.method === 'POST') {
      enviados.push(init.body as FormData);
      return resposta();
    }
    throw new Error(`fetch inesperado: ${url}`);
  });
  vi.stubGlobal('fetch', falso);
  return enviados;
}

function renderizar(grupos: string[]) {
  const aoSemSessao = vi.fn();
  render(<Upload grupos={grupos} aoSemSessao={aoSemSessao} />);
  return aoSemSessao;
}

const arquivo = new File(['Meta de bônus 2027: 12%.'], 'bonus.txt', { type: 'text/plain' });

function preencherEEnviar(grupo: string, titulo = '') {
  fireEvent.change(screen.getByLabelText('Arquivo'), { target: { files: [arquivo] } });
  fireEvent.change(screen.getByLabelText('Grupo de acesso'), { target: { value: grupo } });
  fireEvent.change(screen.getByLabelText('Título (opcional)'), { target: { value: titulo } });
  fireEvent.click(screen.getByRole('button', { name: 'Enviar' }));
}

const opcoes = () =>
  within(screen.getByLabelText('Grupo de acesso'))
    .getAllByRole('option')
    .map((o) => (o as HTMLOptionElement).value);

describe('tela de upload', () => {
  it('o seletor do analista mostra só os dois grupos que vêm do /api/me', () => {
    renderizar(['publico', 'analistas']);

    expect(opcoes()).toEqual(['publico', 'analistas']);
  });

  it('o seletor do gestor mostra os três grupos que vêm do /api/me', () => {
    renderizar(['publico', 'analistas', 'gestores']);

    expect(opcoes()).toEqual(['publico', 'analistas', 'gestores']);
  });

  it('envia arquivo, grupo e título e mostra o título, o id e os trechos', async () => {
    const enviados = fetchFalso(() => json({ documentId: 'doc-42', chunks: 3 }));
    renderizar(['publico', 'analistas', 'gestores']);

    preencherEEnviar('gestores', 'Bônus 2027');

    const resultado = await screen.findByRole('status');
    expect(resultado.textContent).toContain('Bônus 2027');
    expect(resultado.textContent).toContain('doc-42');
    expect(resultado.textContent).toContain('3 trechos');
    const form = enviados[0]!;
    expect((form.get('file') as File).name).toBe('bonus.txt');
    expect(form.get('accessGroup')).toBe('gestores');
    expect(form.get('title')).toBe('Bônus 2027');
  });

  it('sem título, não manda o campo e mostra o nome do arquivo', async () => {
    const enviados = fetchFalso(() => json({ documentId: 'doc-1', chunks: 1 }));
    renderizar(['publico']);

    preencherEEnviar('publico');

    expect((await screen.findByRole('status')).textContent).toContain('bonus.txt');
    expect(enviados[0]!.has('title')).toBe(false);
  });

  it('desabilita o botão durante o envio', async () => {
    let responder!: (r: Response) => void;
    const enviados = fetchFalso(() => new Promise<Response>((r) => (responder = r)));
    renderizar(['publico']);

    preencherEEnviar('publico');
    const botao = screen.getByRole('button', { name: 'Enviando…' }) as HTMLButtonElement;
    expect(botao.disabled).toBe(true);
    fireEvent.click(botao);
    expect(enviados).toHaveLength(1);

    responder(json({ documentId: 'doc-1', chunks: 1 }));
    await screen.findByRole('status');
    expect((screen.getByRole('button', { name: 'Enviar' }) as HTMLButtonElement).disabled).toBe(false);
  });

  it.each([
    [403, /seu perfil não pode enviar para esse grupo/i],
    [413, /passa do tamanho máximo/i],
    [415, /tipo de arquivo não suportado/i],
    [422, /não tem texto que dê para extrair/i],
    [500, /o servidor respondeu 500/i],
  ])('o erro %i aparece com mensagem própria', async (status, mensagem) => {
    fetchFalso(() => json({ error: 'x' }, status));
    renderizar(['publico']);

    preencherEEnviar('publico');

    expect((await screen.findByRole('alert')).textContent).toMatch(mensagem);
    expect(screen.queryByRole('status')).toBeNull();
  });

  it('o 401 leva ao login', async () => {
    fetchFalso(() => json({ error: 'sem_sessao' }, 401));
    const aoSemSessao = renderizar(['publico']);

    preencherEEnviar('publico');

    await vi.waitFor(() => expect(aoSemSessao).toHaveBeenCalledOnce());
  });
});
