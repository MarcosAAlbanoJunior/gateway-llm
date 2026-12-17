import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import type { AddressInfo } from 'node:net';
import { construirApp } from '../src/app.ts';
import { aiCoreDuble, cookieDeSessao, oidcDuble } from './duble.ts';

const aiCore = await aiCoreDuble();
after(() => aiCore.fechar());

async function logar(app: Awaited<ReturnType<typeof construirApp>>) {
  const inicio = await app.inject({ method: 'GET', url: '/api/auth/login' });
  const cookieDoLogin = cookieDeSessao(inicio.headers['set-cookie']);
  const callback = await app.inject({
    method: 'GET',
    url: '/api/auth/callback?code=c1&state=e1',
    headers: { cookie: cookieDoLogin },
  });
  return { inicio, callback, cookieDoLogin, cookie: cookieDeSessao(callback.headers['set-cookie']) };
}

test('login redireciona ao Keycloak com cookie httpOnly, Secure e SameSite=Lax', async () => {
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: aiCore.url });

  const inicio = await app.inject({ method: 'GET', url: '/api/auth/login' });

  assert.equal(inicio.statusCode, 302);
  assert.equal(inicio.headers.location, 'http://keycloak.teste/auth?state=e1');
  const setCookie = String(inicio.headers['set-cookie']);
  assert.match(setCookie, /HttpOnly/);
  assert.match(setCookie, /Secure/);
  assert.match(setCookie, /SameSite=Lax/);
});

test('callback troca o código com o PKCE da sessão e troca o id da sessão', async () => {
  const { oidc, chamadas } = oidcDuble();
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: aiCore.url });

  const { callback, cookieDoLogin, cookie } = await logar(app);

  assert.equal(callback.statusCode, 302);
  assert.equal(callback.headers.location, '/');
  assert.deepEqual(chamadas, [
    { url: 'http://localhost:3000/api/auth/callback?code=c1&state=e1', verificador: 'v1', estado: 'e1' },
  ]);
  assert.notEqual(cookie, cookieDoLogin);
});

test('chat repassa a conversa recente ao ai-core, e só os campos do contrato', async () => {
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: aiCore.url });
  const { cookie } = await logar(app);
  const history = [{ question: 'Existe auxílio-creche?', answer: 'Sim [1].' }];

  await app.inject({ method: 'POST', url: '/api/chat', headers: { cookie }, payload: { question: 'e o valor?', history, outro: 1 } });

  assert.deepEqual(JSON.parse(aiCore.requisicoes.at(-1)!.corpo), { question: 'e o valor?', history });
});

test('chat repassa o access token ao ai-core e devolve o SSE em streaming', async () => {
  const app = await construirApp({
    limiteDeUpload: 1_000_000,
    oidc: oidcDuble({ accessToken: 'token-x' }).oidc,
    urlPublica: 'http://localhost:3000',
    aiCoreUrl: aiCore.url,
  });
  const { cookie } = await logar(app);
  await app.listen({ port: 0, host: '127.0.0.1' });
  after(() => app.close());
  const { port } = app.server.address() as AddressInfo;

  const inicio = Date.now();
  const resposta = await fetch(`http://127.0.0.1:${port}/api/chat`, {
    method: 'POST',
    headers: { cookie, 'content-type': 'application/json' },
    body: JSON.stringify({ question: 'oi?' }),
  });
  const leitor = resposta.body!.getReader();
  const primeiro = new TextDecoder().decode((await leitor.read()).value);
  const tempoDoPrimeiro = Date.now() - inicio;
  let resto = '';
  for (let r = await leitor.read(); !r.done; r = await leitor.read()) resto += new TextDecoder().decode(r.value);

  assert.equal(resposta.status, 200);
  assert.match(resposta.headers.get('content-type') ?? '', /^text\/event-stream/);
  assert.match(primeiro, /event:delta/);
  assert.ok(tempoDoPrimeiro < 250, `o primeiro delta levou ${tempoDoPrimeiro} ms: o BFF acumulou o stream`);
  assert.match(resto, /event:final/);
  const ultima = aiCore.requisicoes.at(-1)!;
  assert.equal(ultima.authorization, 'Bearer token-x');
  assert.deepEqual(JSON.parse(ultima.corpo), { question: 'oi?' });
});

test('chat sem sessão recebe 401 e não chama o ai-core', async () => {
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: aiCore.url });
  const antes = aiCore.requisicoes.length;

  const resposta = await app.inject({ method: 'POST', url: '/api/chat', payload: { question: 'oi' } });

  assert.equal(resposta.statusCode, 401);
  assert.equal(aiCore.requisicoes.length, antes);
});
