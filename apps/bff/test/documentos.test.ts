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

async function appLogado(aiCoreUrl: string) {
  const app = await construirApp({
    oidc: oidcDuble({ accessToken: 'token-do-gestor' }).oidc,
    urlPublica: 'http://localhost:3000',
    aiCoreUrl,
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
  const app = await construirApp({ oidc: oidcDuble().oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: aiCore.url });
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
