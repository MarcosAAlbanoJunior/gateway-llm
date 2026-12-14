import { createServer, type IncomingMessage, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import type { Oidc } from '../src/oidc.ts';
import type { Tokens } from '../src/sessoes.ts';

interface OpcoesDoDuble {
  accessToken?: string;
  /** Segundos até o access token emitido no login expirar. */
  duracao?: number;
  /** O que a renovação devolve; uma função que lança simula refresh token recusado. */
  renovar?: (refreshToken: string) => Promise<Tokens>;
}

/** Keycloak de mentira: devolve tokens fixos e registra o que recebeu. */
export function oidcDuble(opcoes: OpcoesDoDuble = {}) {
  const chamadas: { url: string; verificador: string; estado: string }[] = [];
  const renovacoes: string[] = [];
  const agora = () => Math.floor(Date.now() / 1000);
  const oidc: Oidc = {
    async iniciarLogin() {
      return { url: 'http://keycloak.teste/auth?state=e1', verificador: 'v1', estado: 'e1' };
    },
    async concluirLogin(url, verificador, estado) {
      chamadas.push({ url: url.href, verificador, estado });
      return {
        accessToken: opcoes.accessToken ?? 'token-do-analista',
        refreshToken: 'refresh-1',
        idToken: 'id-token-1',
        expiraEm: agora() + (opcoes.duracao ?? 300),
        usuario: { nome: 'analista', perfil: 'analista' },
      };
    },
    async renovar(refreshToken) {
      renovacoes.push(refreshToken);
      if (opcoes.renovar) return opcoes.renovar(refreshToken);
      return {
        accessToken: 'token-renovado',
        refreshToken: 'refresh-2',
        idToken: 'id-token-2',
        expiraEm: agora() + 300,
        usuario: { nome: 'analista', perfil: 'analista' },
      };
    },
    urlDeLogout(idToken) {
      return `http://keycloak.teste/logout?id_token_hint=${idToken}`;
    },
  };
  return { oidc, chamadas, renovacoes };
}

/** ai-core de mentira: responde SSE, com uma pausa entre os eventos, e guarda as requisições. */
export async function aiCoreDuble(pausaMs = 300) {
  const requisicoes: { authorization?: string; corpo: string }[] = [];
  const servidor: Server = createServer(async (req: IncomingMessage, res) => {
    let corpo = '';
    for await (const pedaco of req) corpo += pedaco;
    requisicoes.push({ authorization: req.headers.authorization, corpo });
    res.writeHead(200, { 'content-type': 'text/event-stream' });
    res.write('event:delta\ndata:{"text":"Olá"}\n\n');
    await new Promise((r) => setTimeout(r, pausaMs));
    res.write('event:final\ndata:{}\n\n');
    res.end();
  });
  await new Promise<void>((r) => servidor.listen(0, '127.0.0.1', r));
  const { port } = servidor.address() as AddressInfo;
  return { url: `http://127.0.0.1:${port}`, requisicoes, fechar: () => servidor.close() };
}

/** Linha set-cookie do cookie de sessão. */
export function linhaDoCookie(setCookie: string | string[] | undefined): string {
  const linha = [setCookie ?? []].flat().find((c) => c.startsWith('sessao='));
  if (!linha) throw new Error('sem cookie de sessão');
  return linha;
}

/** Valor do cookie de sessão num header set-cookie, pronto para o header cookie. */
export function cookieDeSessao(setCookie: string | string[] | undefined): string {
  return linhaDoCookie(setCookie).split(';')[0]!;
}
