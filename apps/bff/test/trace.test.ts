import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import type { AddressInfo } from 'node:net';
import { SpanStatusCode } from '@opentelemetry/api';
import { InMemorySpanExporter, SimpleSpanProcessor, type ReadableSpan } from '@opentelemetry/sdk-trace-base';
import { construirApp } from '../src/app.ts';
import { criarTelemetria } from '../src/telemetria.ts';
import { aiCoreDuble, cookieDeSessao, oidcDuble } from './duble.ts';

const aiCore = await aiCoreDuble(10);
const memoria = new InMemorySpanExporter();
const telemetria = criarTelemetria(new SimpleSpanProcessor(memoria));
const app = await subir(aiCore.url);
after(async () => {
  await app.fechar();
  aiCore.fechar();
});

async function subir(aiCoreUrl: string) {
  const app = await construirApp({
    limiteDeUpload: 1_000_000,
    oidc: oidcDuble({ accessToken: 'token-secreto' }).oidc,
    urlPublica: 'http://localhost:3000',
    aiCoreUrl,
    tracer: telemetria.tracer,
  });
  const inicio = await app.inject({ method: 'GET', url: '/api/auth/login' });
  const callback = await app.inject({
    method: 'GET',
    url: '/api/auth/callback?code=codigo-secreto&state=e1',
    headers: { cookie: cookieDeSessao(inicio.headers['set-cookie']) },
  });
  await app.listen({ port: 0, host: '127.0.0.1' });
  const { port } = app.server.address() as AddressInfo;
  return { url: `http://127.0.0.1:${port}`, cookie: cookieDeSessao(callback.headers['set-cookie']), fechar: () => app.close() };
}

/** O span termina quando a conexão fecha, um instante depois de o cliente ler o fim da resposta. */
async function spanDe(nome: string): Promise<ReadableSpan> {
  for (let i = 0; i < 100; i++) {
    const span = memoria.getFinishedSpans().findLast((s) => s.name === nome);
    if (span) return span;
    await new Promise((r) => setTimeout(r, 10));
  }
  throw new Error(`sem o span ${nome}; há ${memoria.getFinishedSpans().map((s) => s.name)}`);
}

const traceparentDe = (span: ReadableSpan) => `00-${span.spanContext().traceId}-${span.spanContext().spanId}-01`;

test('chat abre um span e leva o trace ao ai-core', async () => {
  const resposta = await fetch(`${app.url}/api/chat`, {
    method: 'POST',
    headers: { cookie: app.cookie, 'content-type': 'application/json' },
    body: JSON.stringify({ question: 'pergunta-secreta' }),
  });
  await resposta.text();

  const span = await spanDe('POST /api/chat');
  assert.equal(aiCore.requisicoes.at(-1)!.traceparent, traceparentDe(span));
  assert.equal(span.resource.attributes['service.name'], 'bff');
  assert.deepEqual(span.attributes, {
    'http.request.method': 'POST',
    'http.route': '/api/chat',
    'http.response.status_code': 200,
  });
});

test('o span do chat cobre o streaming inteiro, não só o começo da resposta', async () => {
  const lento = await aiCoreDuble(300);
  const outro = await subir(lento.url);
  after(async () => {
    await outro.fechar();
    lento.fechar();
  });
  memoria.reset();

  await (await fetch(`${outro.url}/api/chat`, {
    method: 'POST',
    headers: { cookie: outro.cookie, 'content-type': 'application/json' },
    body: '{"question":"oi?"}',
  })).text();

  const [segundos, nanos] = (await spanDe('POST /api/chat')).duration;
  assert.ok(segundos * 1000 + nanos / 1e6 >= 290);
});

test('upload e /api/me levam o trace ao ai-core', async () => {
  const corpo = new FormData();
  corpo.set('file', new Blob(['documento-secreto']), 'a.txt');
  await (await fetch(`${app.url}/api/documents`, { method: 'POST', headers: { cookie: app.cookie }, body: corpo })).text();
  assert.equal(aiCore.requisicoes.at(-1)!.traceparent, traceparentDe(await spanDe('POST /api/documents')));

  await (await fetch(`${app.url}/api/me`, { headers: { cookie: app.cookie } })).text();
  assert.equal(aiCore.requisicoes.at(-1)!.traceparent, traceparentDe(await spanDe('GET /api/me')));
});

test('resposta 5xx marca o span com erro', async () => {
  const semAiCore = await subir('http://127.0.0.1:1');
  after(() => semAiCore.fechar());
  memoria.reset();

  const resposta = await fetch(`${semAiCore.url}/api/me`, { headers: { cookie: semAiCore.cookie } });
  await resposta.text();

  assert.equal(resposta.status, 502);
  assert.equal((await spanDe('GET /api/me')).status.code, SpanStatusCode.ERROR);
});

test('chat que o cliente abandona antes da resposta não aparece como 200', async () => {
  const lento = await aiCoreDuble(300, { atrasoDoCabecalhoMs: 300 });
  const outro = await subir(lento.url);
  after(async () => {
    await outro.fechar();
    lento.fechar();
  });
  memoria.reset();

  await assert.rejects(fetch(`${outro.url}/api/chat`, {
    method: 'POST',
    headers: { cookie: outro.cookie, 'content-type': 'application/json' },
    body: '{"question":"oi?"}',
    signal: AbortSignal.timeout(100),
  }));

  const span = await spanDe('POST /api/chat');
  assert.equal(span.attributes['http.response.status_code'], undefined);
  assert.equal(span.status.code, SpanStatusCode.ERROR);
});

test('stream que o ai-core interrompe no meio marca o span com erro', async () => {
  const quebrado = await aiCoreDuble(50, { interromper: true });
  const outro = await subir(quebrado.url);
  after(async () => {
    await outro.fechar();
    quebrado.fechar();
  });
  memoria.reset();

  const resposta = await fetch(`${outro.url}/api/chat`, {
    method: 'POST',
    headers: { cookie: outro.cookie, 'content-type': 'application/json' },
    body: '{"question":"oi?"}',
  });
  await assert.rejects(resposta.text());

  const span = await spanDe('POST /api/chat');
  assert.equal(span.attributes['http.response.status_code'], 200);
  assert.equal(span.status.code, SpanStatusCode.ERROR);
});

test('caminho com caractere codificado também gera span, com o nome da rota', async () => {
  memoria.reset();
  await (await fetch(`${app.url}/%61pi/me`)).text();
  assert.equal((await spanDe('GET /api/me')).attributes['http.response.status_code'], 401);
});

test('só /api gera span, e nenhum leva cookie, token, código de login ou texto', async () => {
  memoria.reset();
  await (await fetch(`${app.url}/`)).text();
  await (await fetch(`${app.url}/api/rota-inexistente?q=busca-secreta`, { headers: { cookie: app.cookie } })).text();
  await (await fetch(`${app.url}/api/auth/callback?code=codigo-secreto`)).text();
  await spanDe('GET /api/auth/callback');

  const spans = memoria.getFinishedSpans();
  assert.deepEqual(spans.map((s) => s.name).sort(), ['GET', 'GET /api/auth/callback']);
  const tudo = JSON.stringify(spans.map((s) => [s.name, s.attributes, s.events, s.status]));
  assert.doesNotMatch(tudo, /secret|sessao=/);
});
