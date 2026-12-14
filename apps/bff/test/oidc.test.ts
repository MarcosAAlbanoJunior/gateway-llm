import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { criarOidc } from '../src/oidc.ts';

const EMISSOR_PUBLICO = 'http://localhost:8080/realms/gateway-llm';

/** Keycloak como os containers o veem: discovery num host interno, emissor no host público. */
const servidor = createServer((req, res) => {
  const interno = `http://127.0.0.1:${(servidor.address() as AddressInfo).port}/realms/gateway-llm`;
  res.writeHead(200, { 'content-type': 'application/json' });
  res.end(JSON.stringify({
    issuer: req.url?.startsWith('/outro') ? 'http://outro/realms/x' : EMISSOR_PUBLICO,
    authorization_endpoint: `${EMISSOR_PUBLICO}/protocol/openid-connect/auth`,
    token_endpoint: `${interno}/protocol/openid-connect/token`,
    jwks_uri: `${interno}/protocol/openid-connect/certs`,
    end_session_endpoint: `${EMISSOR_PUBLICO}/protocol/openid-connect/logout`,
  }));
});
await new Promise<void>((r) => servidor.listen(0, '127.0.0.1', r));
after(() => servidor.close());
const base = `http://127.0.0.1:${(servidor.address() as AddressInfo).port}`;

const cfg = {
  emissor: EMISSOR_PUBLICO,
  clientId: 'bff',
  clientSecret: 'segredo',
  redirectUri: 'http://localhost:3000/api/auth/callback',
  postLogoutRedirectUri: 'http://localhost:3000/',
};

test('com discovery interna, o login aponta para o Keycloak público', async () => {
  const oidc = await criarOidc({ ...cfg, urlDeDescoberta: `${base}/realms/gateway-llm/.well-known/openid-configuration` });

  const { url } = await oidc.iniciarLogin();

  assert.ok(url.startsWith(`${EMISSOR_PUBLICO}/protocol/openid-connect/auth?`), url);
  assert.match(url, /code_challenge_method=S256/);
});

test('recusa discovery cujo emissor não é o esperado', async () => {
  await assert.rejects(
    criarOidc({ ...cfg, urlDeDescoberta: `${base}/outro/.well-known/openid-configuration` }),
    /emissor/,
  );
});
