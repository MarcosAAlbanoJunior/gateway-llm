import { Readable } from 'node:stream';
import type { ReadableStream as StreamDoNode } from 'node:stream/web';
import Fastify, { type FastifyInstance, type FastifyReply, type FastifyRequest } from 'fastify';
import cookie from '@fastify/cookie';
import fastifyStatic from '@fastify/static';
import type { Oidc } from './oidc.ts';
import { Sessoes, type Sessao } from './sessoes.ts';

export const COOKIE_DE_SESSAO = 'sessao';

export interface OpcoesDoApp {
  oidc: Oidc;
  /** URL pública do BFF (a mesma origem do web), usada para montar a URL do callback. */
  urlPublica: string;
  /** URL do ai-core, que recebe o access token no header Authorization (ADR-0009). */
  aiCoreUrl: string;
  /** Pasta do build do web, servida na mesma origem (ADR-0013). Sem ela, só /api. */
  webDist?: string;
  sessoes?: Sessoes;
}

export async function construirApp(opcoes: OpcoesDoApp): Promise<FastifyInstance> {
  const app = Fastify({ logger: false });
  const sessoes = opcoes.sessoes ?? new Sessoes();
  await app.register(cookie);

  const sessaoDe = (req: FastifyRequest): Sessao | undefined => sessoes.obter(req.cookies[COOKIE_DE_SESSAO]);

  const gravarCookie = (reply: FastifyReply, id: string) =>
    // Secure vale também em http://localhost, que os browsers tratam como contexto seguro.
    reply.setCookie(COOKIE_DE_SESSAO, id, { path: '/', httpOnly: true, secure: true, sameSite: 'lax' });

  app.get('/api/auth/login', async (req, reply) => {
    const { url, verificador, estado } = await opcoes.oidc.iniciarLogin();
    sessoes.apagar(req.cookies[COOKIE_DE_SESSAO]);
    gravarCookie(reply, sessoes.criar({ login: { verificador, estado } }));
    return reply.redirect(url);
  });

  app.get('/api/auth/callback', async (req, reply) => {
    const id = req.cookies[COOKIE_DE_SESSAO];
    const login = sessoes.obter(id)?.login;
    if (!login) {
      return reply.code(400).send({ error: 'login_nao_iniciado' });
    }
    const urlDoCallback = new URL(req.url, opcoes.urlPublica);
    const tokens = await opcoes.oidc.concluirLogin(urlDoCallback, login.verificador, login.estado);
    // Sessão nova depois do login, para que um id anterior não sirva de fixação de sessão.
    sessoes.apagar(id);
    gravarCookie(reply, sessoes.criar({ tokens }));
    return reply.redirect('/');
  });

  app.post<{ Body: { question?: unknown } }>('/api/chat', async (req, reply) => {
    const tokens = sessaoDe(req)?.tokens;
    if (!tokens) {
      return reply.code(401).send({ error: 'sem_sessao' });
    }
    const resposta = await fetch(new URL('/chat', opcoes.aiCoreUrl), {
      method: 'POST',
      headers: {
        authorization: `Bearer ${tokens.accessToken}`,
        'content-type': 'application/json',
        accept: 'text/event-stream',
      },
      body: JSON.stringify({ question: req.body?.question }),
    });
    reply.code(resposta.status);
    reply.header('content-type', resposta.headers.get('content-type') ?? 'application/octet-stream');
    reply.header('cache-control', 'no-cache');
    if (!resposta.body) {
      return reply.send();
    }
    // Repassa o stream como chega, sem interpretar nem acumular (ADR-0013).
    return reply.send(Readable.fromWeb(resposta.body as StreamDoNode));
  });

  if (opcoes.webDist) {
    await app.register(fastifyStatic, { root: opcoes.webDist });
  }

  return app;
}
