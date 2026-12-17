import { pipeline, Readable, Transform } from 'node:stream';
import type { ReadableStream as StreamDoNode } from 'node:stream/web';
import Fastify, { type FastifyInstance, type FastifyReply, type FastifyRequest } from 'fastify';
import cookie from '@fastify/cookie';
import fastifyStatic from '@fastify/static';
import type { Tracer } from '@opentelemetry/api';
import type { Oidc } from './oidc.ts';
import { Sessoes, type Sessao, type Tokens } from './sessoes.ts';
import { cabecalhoDoTrace, ehDaApi, rastrear } from './telemetria.ts';

export const COOKIE_DE_SESSAO = 'sessao';

/** Renova o access token quando faltam menos que isto para ele expirar. */
const MARGEM_DE_RENOVACAO_S = 30;

/** Rotas de /api que funcionam sem sessão. */
const ROTAS_PUBLICAS = new Set(['/api/auth/login', '/api/auth/callback', '/api/auth/logout']);

declare module 'fastify' {
  interface FastifyRequest {
    /** Tokens válidos da sessão; o hook de /api os garante nas rotas protegidas. */
    tokens?: Tokens;
  }
}

export interface OpcoesDoApp {
  oidc: Oidc;
  /** URL pública do BFF (a mesma origem do web), usada para montar a URL do callback. */
  urlPublica: string;
  /** URL do ai-core, que recebe o access token no header Authorization (ADR-0009). */
  aiCoreUrl: string;
  /** Tamanho máximo do pedido de upload, em bytes (UPLOAD_MAX_BYTES, o mesmo do ai-core). */
  limiteDeUpload: number;
  /** Pasta do build do web, servida na mesma origem (ADR-0013). Sem ela, só /api. */
  webDist?: string;
  sessoes?: Sessoes;
  /** Sem ele, o BFF não gera traces. */
  tracer?: Tracer;
}

export async function construirApp(opcoes: OpcoesDoApp): Promise<FastifyInstance> {
  const app = Fastify({ logger: false });
  const sessoes = opcoes.sessoes ?? new Sessoes();
  if (opcoes.tracer) rastrear(app, opcoes.tracer);
  await app.register(cookie);

  const sessaoDe = (req: FastifyRequest): Sessao | undefined => sessoes.obter(req.cookies[COOKIE_DE_SESSAO]);

  // Secure vale também em http://localhost, que os browsers tratam como contexto seguro.
  const opcoesDoCookie = { path: '/', httpOnly: true, secure: true, sameSite: 'lax' } as const;
  const gravarCookie = (reply: FastifyReply, id: string) => reply.setCookie(COOKIE_DE_SESSAO, id, opcoesDoCookie);
  const encerrar = (req: FastifyRequest, reply: FastifyReply) => {
    sessoes.apagar(req.cookies[COOKIE_DE_SESSAO]);
    reply.clearCookie(COOKIE_DE_SESSAO, opcoesDoCookie);
  };

  /** Tokens válidos da sessão, renovados se estiverem perto de expirar; undefined se não houver. */
  async function tokensValidos(sessao: Sessao | undefined): Promise<Tokens | undefined> {
    const tokens = sessao?.tokens;
    if (!sessao || !tokens) return undefined;
    if (tokens.expiraEm - Math.floor(Date.now() / 1000) > MARGEM_DE_RENOVACAO_S) return tokens;
    if (!tokens.refreshToken) return undefined;
    sessao.renovando ??= opcoes.oidc.renovar(tokens.refreshToken).finally(() => {
      sessao.renovando = undefined;
    });
    try {
      sessao.tokens = await sessao.renovando;
      return sessao.tokens;
    } catch {
      return undefined;
    }
  }

  // Toda rota de /api, menos login, callback e logout, exige sessão (ADR-0008).
  app.addHook('onRequest', async (req, reply) => {
    if (!ehDaApi(req) || ROTAS_PUBLICAS.has(req.routeOptions.url ?? '')) return;
    const tokens = await tokensValidos(sessaoDe(req));
    if (!tokens) {
      encerrar(req, reply);
      return reply.code(401).send({ error: 'sem_sessao' });
    }
    req.tokens = tokens;
  });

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

  app.post('/api/auth/logout', async (req, reply) => {
    const idToken = sessaoDe(req)?.tokens?.idToken;
    const logado = Boolean(sessaoDe(req)?.tokens);
    encerrar(req, reply);
    // O browser segue para o end-session do Keycloak, que encerra a sessão SSO e volta para /.
    return { redirectTo: logado ? opcoes.oidc.urlDeLogout(idToken) : '/' };
  });

  // Nome do token; perfil e grupos do ai-core, que tem a regra (ADR-0010). Erro do ai-core passa
  // adiante com o status dele, sem grupos inventados, exceto o 401: a sessão do BFF é válida, e
  // mandar o browser ao login daria o mesmo token e o mesmo 401, em loop. Vira 502.
  app.get('/api/me', async (req, reply) => {
    let resposta: Response;
    try {
      resposta = await fetch(new URL('/me', opcoes.aiCoreUrl), {
        headers: { authorization: `Bearer ${req.tokens!.accessToken}`, accept: 'application/json', ...cabecalhoDoTrace(req) },
      });
    } catch {
      return reply.code(502).send({ error: 'ai_core_indisponivel' });
    }
    if (resposta.status === 401) {
      return reply.code(502).send({ error: 'ai_core_recusou_o_token' });
    }
    if (!resposta.ok) {
      return reply.code(resposta.status).send({ error: 'ai_core_recusou' });
    }
    const { profile, groups } = (await resposta.json()) as { profile: string; groups: string[] };
    return { nome: req.tokens!.usuario.nome, perfil: profile, grupos: groups };
  });

  app.post<{ Body: { question?: unknown; history?: unknown } }>('/api/chat', async (req, reply) => {
    const tokens = req.tokens!;
    const resposta = await fetch(new URL('/chat', opcoes.aiCoreUrl), {
      method: 'POST',
      headers: {
        authorization: `Bearer ${tokens.accessToken}`,
        'content-type': 'application/json',
        accept: 'text/event-stream',
        ...cabecalhoDoTrace(req),
      },
      // Quem confere os limites da conversa é o ai-core (§5.3).
      body: JSON.stringify({ question: req.body?.question, history: req.body?.history }),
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

  // Upload: o multipart segue ao ai-core como chegou, em stream, sem parser nem acúmulo (ADR-0013).
  // O parser que não lê nada vale só neste escopo; as outras rotas continuam recusando multipart.
  await app.register(async (escopo) => {
    escopo.addContentTypeParser('multipart/form-data', (_req, _payload, done) => done(null));
    escopo.post('/api/documents', async (req, reply) => {
      // Um <form> de outro site manda multipart sem preflight e com o cookie (SameSite=Lax não barra
      // outra porta de localhost). O browser sempre manda Origin nesse POST; só a nossa passa.
      const origem = req.headers.origin;
      if (origem !== undefined && origem !== new URL(opcoes.urlPublica).origin) {
        return reply.code(403).send({ error: 'origem_invalida' });
      }
      // Acima do limite: 413 sem repassar nada. O tamanho declarado já decide; sem ele, o contador
      // corta o stream no byte que passa do limite e o pedido ao ai-core é abortado. O resto do corpo
      // o Node descarta depois da resposta: fechar a conexão no meio do envio faria o browser ver erro
      // de rede em vez do 413.
      const grandeDemais = () => reply.code(413).send({ error: 'arquivo_grande_demais' });
      const declarado = Number(req.headers['content-length']);
      if (Number.isFinite(declarado) && declarado > opcoes.limiteDeUpload) {
        return grandeDemais();
      }
      const aborto = new AbortController();
      let contados = 0;
      let excedeu = false;
      const contador = new Transform({
        transform(pedaco: Buffer, _codificacao, seguir) {
          contados += pedaco.length;
          if (contados > opcoes.limiteDeUpload) {
            excedeu = true;
            aborto.abort();
            return seguir(new Error('upload acima do limite'));
          }
          seguir(null, pedaco);
        },
      });
      // pipeline, e não pipe: se o cliente desiste no meio, o contador é destruído e o pedido ao
      // ai-core é abortado, em vez de ficar esperando o resto do corpo.
      pipeline(req.raw, contador, (erro) => {
        if (erro) aborto.abort();
      });
      // Corpo em stream exige duplex 'half', que o tipo RequestInit do TypeScript ainda não tem.
      const pedido: RequestInit & { duplex: 'half' } = {
        method: 'POST',
        headers: {
          authorization: `Bearer ${req.tokens!.accessToken}`,
          'content-type': req.headers['content-type']!,
          ...cabecalhoDoTrace(req),
        },
        body: Readable.toWeb(contador) as ReadableStream<Uint8Array>,
        duplex: 'half',
        signal: aborto.signal,
      };
      let resposta: Response;
      try {
        resposta = await fetch(new URL('/documents', opcoes.aiCoreUrl), pedido);
      } catch {
        if (excedeu) return grandeDemais();
        return reply.code(502).send({ error: 'ai_core_indisponivel' });
      }
      reply.code(resposta.status);
      reply.header('content-type', resposta.headers.get('content-type') ?? 'application/json');
      return reply.send(Buffer.from(await resposta.arrayBuffer()));
    });
  });

  // Rota de /api que não existe, com sessão: 404 em JSON (sem sessão o hook já respondeu 401).
  app.setNotFoundHandler(async (req, reply) => reply.code(404).send({ error: 'nao_encontrado', path: req.url }));

  if (opcoes.webDist) {
    await app.register(fastifyStatic, { root: opcoes.webDist });
  }

  return app;
}
