import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { construirApp } from '../src/app.ts';
import { aiCoreDuble, cookieDeSessao, linhaDoCookie, oidcDuble } from './duble.ts';

const aiCore = await aiCoreDuble(0);
after(() => aiCore.fechar());

const URL_PUBLICA = 'http://localhost:3000';

async function appLogado(duble = oidcDuble()) {
  const app = await construirApp({ oidc: duble.oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });
  const inicio = await app.inject({ method: 'GET', url: '/api/auth/login' });
  const callback = await app.inject({
    method: 'GET',
    url: '/api/auth/callback?code=c1&state=e1',
    headers: { cookie: cookieDeSessao(inicio.headers['set-cookie']) },
  });
  const setCookie = callback.headers['set-cookie'];
  return { app, duble, cookie: cookieDeSessao(setCookie), linha: linhaDoCookie(setCookie) };
}

const perguntar = (app: Awaited<ReturnType<typeof construirApp>>, cookie?: string) =>
  app.inject({
    method: 'POST',
    url: '/api/chat',
    payload: { question: 'oi' },
    headers: cookie ? { cookie } : {},
  });

for (const [metodo, url] of [['GET', '/api/me'], ['POST', '/api/chat'], ['GET', '/api/qualquer-coisa']] as const) {
  test(`${metodo} ${url} sem sessão responde 401`, async () => {
    const app = await construirApp({ oidc: oidcDuble().oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });

    const resposta = await app.inject({ method: metodo, url });

    assert.equal(resposta.statusCode, 401);
  });
}

test('cookie desconhecido conta como sem sessão', async () => {
  const app = await construirApp({ oidc: oidcDuble().oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });

  assert.equal((await app.inject({ method: 'GET', url: '/api/me', headers: { cookie: 'sessao=inventado' } })).statusCode, 401);
});

test('o cookie de sessão é httpOnly, Secure, SameSite=Lax e não carrega token', async () => {
  const { linha } = await appLogado();

  assert.match(linha, /HttpOnly/);
  assert.match(linha, /Secure/);
  assert.match(linha, /SameSite=Lax/);
  assert.doesNotMatch(linha, /token|refresh|eyJ/);
});

test('/api/me devolve nome e perfil, sem token', async () => {
  const { app, cookie } = await appLogado();

  const resposta = await app.inject({ method: 'GET', url: '/api/me', headers: { cookie } });

  assert.equal(resposta.statusCode, 200);
  assert.deepEqual(resposta.json(), { nome: 'analista', perfil: 'analista' });
  assert.doesNotMatch(resposta.body, /token/);
});

test('renova o access token perto de expirar antes de chamar o ai-core', async () => {
  const { app, cookie, duble } = await appLogado(oidcDuble({ duracao: 10 }));

  const resposta = await perguntar(app, cookie);

  assert.equal(resposta.statusCode, 200);
  assert.deepEqual(duble.renovacoes, ['refresh-1']);
  assert.equal(aiCore.requisicoes.at(-1)!.authorization, 'Bearer token-renovado');
});

test('não renova o access token que ainda está longe de expirar', async () => {
  const { app, cookie, duble } = await appLogado(oidcDuble({ duracao: 300 }));

  await perguntar(app, cookie);

  assert.deepEqual(duble.renovacoes, []);
});

test('renovação recusada encerra a sessão e responde 401', async () => {
  const duble = oidcDuble({
    duracao: 10,
    renovar: async () => {
      throw new Error('invalid_grant');
    },
  });
  const { app, cookie } = await appLogado(duble);

  const resposta = await perguntar(app, cookie);

  assert.equal(resposta.statusCode, 401);
  assert.match(linhaDoCookie(resposta.headers['set-cookie']), /Expires=Thu, 01 Jan 1970/);
  assert.equal((await app.inject({ method: 'GET', url: '/api/me', headers: { cookie } })).statusCode, 401);
});

test('logout encerra a sessão, apaga o cookie e devolve a URL de logout do Keycloak', async () => {
  const { app, cookie } = await appLogado();

  const resposta = await app.inject({ method: 'POST', url: '/api/auth/logout', headers: { cookie } });

  assert.equal(resposta.statusCode, 200);
  assert.deepEqual(resposta.json(), { redirectTo: 'http://keycloak.teste/logout?id_token_hint=id-token-1' });
  assert.match(linhaDoCookie(resposta.headers['set-cookie']), /Expires=Thu, 01 Jan 1970/);
  assert.equal((await app.inject({ method: 'GET', url: '/api/me', headers: { cookie } })).statusCode, 401);
});

test('logout sem sessão volta para a página inicial', async () => {
  const app = await construirApp({ oidc: oidcDuble().oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });

  const resposta = await app.inject({ method: 'POST', url: '/api/auth/logout' });

  assert.equal(resposta.statusCode, 200);
  assert.deepEqual(resposta.json(), { redirectTo: '/' });
});

test('duas requisições simultâneas com o token perto de expirar renovam uma vez só', async () => {
  const { app, cookie, duble } = await appLogado(oidcDuble({ duracao: 10 }));

  const [a, b] = await Promise.all([
    app.inject({ method: 'GET', url: '/api/me', headers: { cookie } }),
    app.inject({ method: 'GET', url: '/api/me', headers: { cookie } }),
  ]);

  assert.equal(a.statusCode, 200);
  assert.equal(b.statusCode, 200);
  assert.deepEqual(duble.renovacoes, ['refresh-1']);
});
