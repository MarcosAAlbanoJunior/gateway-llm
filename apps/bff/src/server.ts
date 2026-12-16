import { fileURLToPath } from 'node:url';
import { construirApp } from './app.ts';
import { desligar } from './desligar.ts';
import { criarOidc } from './oidc.ts';
import { criarTelemetria, exportarPara } from './telemetria.ts';

function exigir(nome: string): string {
  const valor = process.env[nome];
  if (!valor) {
    throw new Error(`defina ${nome}`);
  }
  return valor;
}

const limiteDeUpload = Number(exigir('UPLOAD_MAX_BYTES'));
if (!Number.isSafeInteger(limiteDeUpload) || limiteDeUpload <= 0) {
  throw new Error('UPLOAD_MAX_BYTES precisa ser um número inteiro de bytes, maior que zero');
}

const urlPublica = process.env.BFF_URL_PUBLICA ?? 'http://localhost:3000';
const oidc = await criarOidc({
  emissor: process.env.KEYCLOAK_ISSUER ?? 'http://localhost:8080/realms/gateway-llm',
  clientId: process.env.KC_BFF_CLIENT_ID ?? 'bff',
  clientSecret: exigir('KC_BFF_CLIENT_SECRET'),
  redirectUri: new URL('/api/auth/callback', urlPublica).href,
  postLogoutRedirectUri: new URL('/', urlPublica).href,
  urlDeDescoberta: process.env.KEYCLOAK_DISCOVERY_URL,
});

const telemetria = criarTelemetria(exportarPara(process.env.OTEL_EXPORTER_OTLP_ENDPOINT ?? 'http://localhost:4318'));

const app = await construirApp({
  oidc,
  urlPublica,
  aiCoreUrl: process.env.AI_CORE_URL ?? 'http://localhost:8090',
  limiteDeUpload,
  webDist: process.env.WEB_DIST ?? fileURLToPath(new URL('../../web/dist', import.meta.url)),
  tracer: telemetria.tracer,
});

for (const sinal of ['SIGTERM', 'SIGINT'] as const) {
  process.once(sinal, () => void desligar(app, telemetria.encerrar).finally(() => process.exit(0)));
}

await app.listen({ host: process.env.BFF_HOST ?? '127.0.0.1', port: Number(process.env.PORT ?? 3000) });
console.log(`bff em ${urlPublica}`);
