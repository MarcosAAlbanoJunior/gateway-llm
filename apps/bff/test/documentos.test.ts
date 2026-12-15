import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { construirApp } from '../src/app.ts';
import { cookieDeSessao, oidcDuble } from './duble.ts';

interface Recebida {
  authorization?: string;
  contentType?: string;
  corpo: Buffer;
}

/** ai-core de mentira para POST /documents: guarda o que recebeu e responde com o status dado. */
async function aiCoreDeDocumentos(status = 200, corpo = '{"documentId":"doc-1","chunks":2}') {
  const recebidas: Recebida[] = [];
  const servidor: Server = createServer(async (req, res) => {
    const pedacos: Buffer[] = [];
    for await (const p of req) pedacos.push(p as Buffer);
    recebidas.push({
      authorization: req.headers.authorization,
      contentType: req.headers['content-type'],
      corpo: Buffer.concat(pedacos),
    });
    res.writeHead(status, { 'content-type': 'application/json' });
    res.end(corpo);
  });
  await new Promise<void>((r) => servidor.listen(0, '127.0.0.1', r));
  after(() => servidor.close());
  const { port } = servidor.address() as AddressInfo;
  return { url: `http://127.0.0.1:${port}`, recebidas };
}

/** Limite de upload dos testes: pequeno, para o 413 não exigir arquivo grande. */
const LIMITE = 64 * 1024;

/**
 * ai-core de mentira que conta os bytes conforme chegam: avisa no primeiro pedaço (para provar o
 * stream) e registra se o pedido foi interrompido antes do fim.
 */
async function aiCoreQueConta() {
  const estado = { bytes: 0, completo: false, interrompido: false };
  let avisarPrimeiro!: () => void;
  const primeiroPedaco = new Promise<void>((r) => (avisarPrimeiro = r));
  const servidor: Server = createServer(async (req, res) => {
    req.on('data', (p: Buffer) => {
      estado.bytes += p.length;
      avisarPrimeiro();
    });
    req.on('end', () => {
      estado.completo = true;
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end('{"documentId":"doc-1","chunks":1}');
    });
    req.on('aborted', () => (estado.interrompido = true));
    req.on('error', () => (estado.interrompido = true));
  });
  await new Promise<void>((r) => servidor.listen(0, '127.0.0.1', r));
  after(() => servidor.close());
  const { port } = servidor.address() as AddressInfo;
  return { url: `http://127.0.0.1:${port}`, estado, primeiroPedaco };
}

/** Um corpo em stream: entrega `inicio`, espera `liberar` e entrega `resto`. */
function corpoEmDuasPartes(inicio: Uint8Array, liberar: Promise<unknown>, resto: Uint8Array) {
  return new ReadableStream<Uint8Array>({
    async start(c) {
      c.enqueue(inicio);
      await liberar;
      c.enqueue(resto);
      c.close();
    },
  });
}

const fronteira = '----fronteira';
const cabecalhoDaParte = new TextEncoder().encode(
  `--${fronteira}\r\nContent-Disposition: form-data; name="file"; filename="a.txt"\r\nContent-Type: text/plain\r\n\r\n`,
);

async function appLogado(aiCoreUrl: string) {
  const app = await construirApp({
    oidc: oidcDuble({ accessToken: 'token-do-gestor' }).oidc,
    urlPublica: 'http://localhost:3000',
    aiCoreUrl,
    limiteDeUpload: LIMITE,
  });
  const inicio = await app.inject({ method: 'GET', url: '/api/auth/login' });
  const callback = await app.inject({
    method: 'GET',
    url: '/api/auth/callback?code=c1&state=e1',
    headers: { cookie: cookieDeSessao(inicio.headers['set-cookie']) },
  });
  await app.listen({ port: 0, host: '127.0.0.1' });
  after(() => app.close());
  const { port } = app.server.address() as AddressInfo;
  return { base: `http://127.0.0.1:${port}`, cookie: cookieDeSessao(callback.headers['set-cookie']) };
}

function formulario() {
  const form = new FormData();
  form.append('file', new Blob(['Meta de bônus 2027: 12%.'], { type: 'text/plain' }), 'bonus.txt');
  form.append('accessGroup', 'gestores');
  return form;
}

test('upload repassa o multipart intacto ao ai-core com o access token e devolve a resposta dele', async () => {
  const aiCore = await aiCoreDeDocumentos();
  const { base, cookie } = await appLogado(aiCore.url);
  const pedido = new Request(`${base}/api/documents`, { method: 'POST', headers: { cookie }, body: formulario() });
  const enviado = Buffer.from(await pedido.clone().arrayBuffer());

  const resposta = await fetch(pedido);

  assert.equal(resposta.status, 200);
  assert.deepEqual(await resposta.json(), { documentId: 'doc-1', chunks: 2 });
  const recebida = aiCore.recebidas.at(-1)!;
  assert.equal(recebida.authorization, 'Bearer token-do-gestor');
  assert.equal(recebida.contentType, pedido.headers.get('content-type'));
  assert.ok(recebida.corpo.equals(enviado), 'o corpo chegou ao ai-core diferente do enviado');
});

test('upload devolve o status e o corpo de recusa do ai-core', async () => {
  const aiCore = await aiCoreDeDocumentos(403, '{"error":"grupo_fora_do_alcance"}');
  const { base, cookie } = await appLogado(aiCore.url);

  const resposta = await fetch(`${base}/api/documents`, { method: 'POST', headers: { cookie }, body: formulario() });

  assert.equal(resposta.status, 403);
  assert.deepEqual(await resposta.json(), { error: 'grupo_fora_do_alcance' });
});

test('upload sem sessão recebe 401 e não chama o ai-core', async () => {
  const aiCore = await aiCoreDeDocumentos();
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: aiCore.url });
  await app.listen({ port: 0, host: '127.0.0.1' });
  after(() => app.close());
  const { port } = app.server.address() as AddressInfo;

  const resposta = await fetch(`http://127.0.0.1:${port}/api/documents`, { method: 'POST', body: formulario() });

  assert.equal(resposta.status, 401);
  assert.equal(aiCore.recebidas.length, 0);
});

test('upload vindo de outra origem recebe 403 e não chama o ai-core', async () => {
  const aiCore = await aiCoreDeDocumentos();
  const { base, cookie } = await appLogado(aiCore.url);

  const resposta = await fetch(`${base}/api/documents`, {
    method: 'POST',
    headers: { cookie, origin: 'http://localhost:5173' },
    body: formulario(),
  });

  assert.equal(resposta.status, 403);
  assert.deepEqual(await resposta.json(), { error: 'origem_invalida' });
  assert.equal(aiCore.recebidas.length, 0);
});

test('upload da própria origem pública segue para o ai-core', async () => {
  const aiCore = await aiCoreDeDocumentos();
  const { base, cookie } = await appLogado(aiCore.url);

  const resposta = await fetch(`${base}/api/documents`, {
    method: 'POST',
    headers: { cookie, origin: 'http://localhost:3000' },
    body: formulario(),
  });

  assert.equal(resposta.status, 200);
  assert.equal(aiCore.recebidas.length, 1);
});

test('upload com content-length acima do limite recebe 413 e não chama o ai-core', async () => {
  const aiCore = await aiCoreDeDocumentos();
  const { base, cookie } = await appLogado(aiCore.url);
  const form = new FormData();
  form.append('file', new Blob([new Uint8Array(LIMITE + 1)], { type: 'text/plain' }), 'grande.txt');
  form.append('accessGroup', 'gestores');

  const resposta = await fetch(`${base}/api/documents`, { method: 'POST', headers: { cookie }, body: form });

  assert.equal(resposta.status, 413);
  assert.deepEqual(await resposta.json(), { error: 'arquivo_grande_demais' });
  assert.equal(aiCore.recebidas.length, 0);
});

test('upload sem content-length que passa do limite no meio recebe 413 e o ai-core não recebe o resto', async () => {
  const aiCore = await aiCoreQueConta();
  const { base, cookie } = await appLogado(aiCore.url);
  const corpo = corpoEmDuasPartes(cabecalhoDaParte, aiCore.primeiroPedaco, new Uint8Array(2 * LIMITE));

  const resposta = await fetch(`${base}/api/documents`, {
    method: 'POST',
    headers: { cookie, 'content-type': `multipart/form-data; boundary=${fronteira}` },
    body: corpo,
    duplex: 'half',
  } as RequestInit);

  assert.equal(resposta.status, 413);
  assert.deepEqual(await resposta.json(), { error: 'arquivo_grande_demais' });
  assert.equal(aiCore.estado.completo, false, 'o ai-core recebeu o pedido inteiro');
  assert.ok(aiCore.estado.bytes <= LIMITE, `o ai-core recebeu ${aiCore.estado.bytes} bytes, acima do limite`);
});

test('upload chega ao ai-core em stream: os primeiros bytes chegam antes de o cliente terminar', async () => {
  const aiCore = await aiCoreQueConta();
  const { base, cookie } = await appLogado(aiCore.url);
  const fim = new TextEncoder().encode(`conteúdo\r\n--${fronteira}--\r\n`);
  // O resto só sai depois que o ai-core recebe o começo; se o BFF acumulasse, o prazo estoura.
  const prazo = new Promise((_, falhar) =>
    setTimeout(() => falhar(new Error('o ai-core não recebeu nada antes do fim do envio')), 2000).unref(),
  );
  const corpo = corpoEmDuasPartes(cabecalhoDaParte, Promise.race([aiCore.primeiroPedaco, prazo]), fim);

  const resposta = await fetch(`${base}/api/documents`, {
    method: 'POST',
    headers: { cookie, 'content-type': `multipart/form-data; boundary=${fronteira}` },
    body: corpo,
    duplex: 'half',
  } as RequestInit);

  assert.equal(resposta.status, 200);
  assert.equal(aiCore.estado.completo, true);
  assert.equal(aiCore.estado.bytes, cabecalhoDaParte.length + fim.length);
});

test('upload abandonado pelo cliente no meio interrompe o pedido ao ai-core', async () => {
  const aiCore = await aiCoreQueConta();
  const { base, cookie } = await appLogado(aiCore.url);
  const desistir = new AbortController();
  // O cliente manda o começo e, quando ele chega ao ai-core, desiste sem mandar o resto.
  const corpo = new ReadableStream<Uint8Array>({
    async start(c) {
      c.enqueue(cabecalhoDaParte);
      await aiCore.primeiroPedaco;
      desistir.abort();
    },
  });

  await fetch(`${base}/api/documents`, {
    method: 'POST',
    headers: { cookie, 'content-type': `multipart/form-data; boundary=${fronteira}` },
    body: corpo,
    duplex: 'half',
    signal: desistir.signal,
  } as RequestInit).catch(() => {});

  const prazo = Date.now() + 2000;
  while (!aiCore.estado.interrompido && Date.now() < prazo) await new Promise((r) => setTimeout(r, 20));
  assert.equal(aiCore.estado.interrompido, true, 'o pedido ao ai-core ficou pendurado');
  assert.equal(aiCore.estado.completo, false);
});
