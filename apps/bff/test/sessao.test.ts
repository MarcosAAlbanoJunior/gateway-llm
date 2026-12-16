import { after, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { construirApp } from '../src/app.ts';
import { aiCoreDuble, cookieDeSessao, linhaDoCookie, ME_DO_ANALISTA, oidcDuble } from './duble.ts';

const aiCore = await aiCoreDuble(0);
after(() => aiCore.fechar());
beforeEach(() => {
  aiCore.estado.me = ME_DO_ANALISTA;
});

const URL_PUBLICA = 'http://localhost:3000';

async function appLogado(duble = oidcDuble()) {
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: duble.oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });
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
    const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });

    const resposta = await app.inject({ method: metodo, url });

    assert.equal(resposta.statusCode, 401);
  });
}

test('cookie desconhecido conta como sem sessão', async () => {
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });

  assert.equal((await app.inject({ method: 'GET', url: '/api/me', headers: { cookie: 'sessao=inventado' } })).statusCode, 401);
});

test('o cookie de sessão é httpOnly, Secure, SameSite=Lax e não carrega token', async () => {
  const { linha } = await appLogado();

  assert.match(linha, /HttpOnly/);
  assert.match(linha, /Secure/);
  assert.match(linha, /SameSite=Lax/);
  assert.doesNotMatch(linha, /token|refresh|eyJ/);
});

test('/api/me devolve o nome do token e o perfil e os grupos do ai-core, sem token', async () => {
  const { app, cookie } = await appLogado();
  aiCore.estado.me = { status: 200, corpo: { profile: 'gestor', groups: ['publico', 'analistas', 'gestores'] } };

  const resposta = await app.inject({ method: 'GET', url: '/api/me', headers: { cookie } });

  assert.equal(resposta.statusCode, 200);
  assert.deepEqual(resposta.json(), { nome: 'analista', perfil: 'gestor', grupos: ['publico', 'analistas', 'gestores'] });
  assert.doesNotMatch(resposta.body, /token/);
  const pedido = aiCore.requisicoes.at(-1)!;
  assert.equal(pedido.url, '/me');
  assert.equal(pedido.authorization, 'Bearer token-do-analista');
});

test('/api/me repassa o 403 do ai-core sem inventar grupos', async () => {
  const { app, cookie } = await appLogado();
  aiCore.estado.me = { status: 403, corpo: { error: 'perfil_invalido' } };

  const resposta = await app.inject({ method: 'GET', url: '/api/me', headers: { cookie } });

  assert.equal(resposta.statusCode, 403);
  assert.equal(resposta.json().grupos, undefined);
});

test('/api/me troca o 401 do ai-core por 502, para o web não voltar ao login em loop', async () => {
  // A sessão do BFF é válida; se o ai-core recusa o token, o login de novo daria o mesmo token.
  const { app, cookie } = await appLogado();
  aiCore.estado.me = { status: 401, corpo: {} };

  const resposta = await app.inject({ method: 'GET', url: '/api/me', headers: { cookie } });

  assert.equal(resposta.statusCode, 502);
  assert.deepEqual(resposta.json(), { error: 'ai_core_recusou_o_token' });
});

test('/api/me responde 502 quando o ai-core não responde', async () => {
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: URL_PUBLICA, aiCoreUrl: 'http://127.0.0.1:9' });
  const inicio = await app.inject({ method: 'GET', url: '/api/auth/login' });
  const callback = await app.inject({
    method: 'GET',
    url: '/api/auth/callback?code=c1&state=e1',
    headers: { cookie: cookieDeSessao(inicio.headers['set-cookie']) },
  });

  const resposta = await app.inject({
    method: 'GET',
    url: '/api/me',
    headers: { cookie: cookieDeSessao(callback.headers['set-cookie']) },
  });

  assert.equal(resposta.statusCode, 502);
  assert.deepEqual(resposta.json(), { error: 'ai_core_indisponivel' });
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
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: URL_PUBLICA, aiCoreUrl: aiCore.url });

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

test('caminho de /api com caractere codificado também exige sessão', async () => {
  const app = await construirApp({ limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: 'http://127.0.0.1:1' });

  for (const url of ['/%61pi/me', '/api/%6de', '/api/nao-existe']) {
    assert.equal((await app.inject({ method: 'GET', url })).statusCode, 401, url);
  }
});
