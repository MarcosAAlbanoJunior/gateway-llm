import { test } from 'node:test';
import assert from 'node:assert/strict';
import type { AddressInfo } from 'node:net';
import { SimpleSpanProcessor, type ReadableSpan, type SpanExporter } from '@opentelemetry/sdk-trace-base';
import { construirApp } from '../src/app.ts';
import { desligar } from '../src/desligar.ts';
import { criarTelemetria } from '../src/telemetria.ts';
import { aiCoreDuble, cookieDeSessao, oidcDuble } from './duble.ts';

/** Sobe o BFF, começa um chat que leva `pausaMs` e desliga no meio, com limite de 300 ms. */
async function desligarNoMeioDoChat(pausaMs: number) {
  const enviados: ReadableSpan[] = [];
  const exportador: SpanExporter = {
    export: (spans, pronto) => { enviados.push(...spans); pronto({ code: 0 }); },
    shutdown: async () => {},
  };
  const telemetria = criarTelemetria(new SimpleSpanProcessor(exportador));
  const aiCore = await aiCoreDuble(pausaMs);
  const app = await construirApp({
    limiteDeUpload: 1_000_000, oidc: oidcDuble().oidc, urlPublica: 'http://localhost:3000', aiCoreUrl: aiCore.url, tracer: telemetria.tracer,
  });
  const inicio = await app.inject({ method: 'GET', url: '/api/auth/login' });
  const callback = await app.inject({
    method: 'GET', url: '/api/auth/callback?code=c1&state=e1', headers: { cookie: cookieDeSessao(inicio.headers['set-cookie']) },
  });
  await app.listen({ port: 0, host: '127.0.0.1' });
  const resposta = await fetch(`http://127.0.0.1:${(app.server.address() as AddressInfo).port}/api/chat`, {
    method: 'POST',
    headers: { cookie: cookieDeSessao(callback.headers['set-cookie']), 'content-type': 'application/json' },
    body: '{"question":"oi?"}',
  });
  const corpo = resposta.text().catch(() => 'cortado');

  await desligar(app, telemetria.encerrar, 300);

  const span = enviados.find((s) => s.name === 'POST /api/chat');
  aiCore.fechar();
  return { corpo: await corpo, span };
}

test('ao desligar, a resposta em andamento termina e o span dela é enviado', async () => {
  const { corpo, span } = await desligarNoMeioDoChat(100);

  assert.match(corpo, /event:final/);
  assert.ok(span);
  assert.equal(span.attributes['error.type'], undefined);
});

test('ao desligar, a resposta que passa do limite é cortada e o span dela é enviado como interrompido', async () => {
  const { corpo, span } = await desligarNoMeioDoChat(5_000);

  assert.equal(corpo, 'cortado');
  assert.ok(span);
  assert.equal(span.attributes['error.type'], 'resposta_interrompida');
});
