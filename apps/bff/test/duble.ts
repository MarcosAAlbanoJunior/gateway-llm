import { createServer, type IncomingMessage, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import type { Oidc } from '../src/oidc.ts';

/** Keycloak de mentira: devolve tokens fixos e registra o que recebeu no callback. */
export function oidcDuble(accessToken = 'token-do-analista') {
  const chamadas: { url: string; verificador: string; estado: string }[] = [];
  const oidc: Oidc = {
    async iniciarLogin() {
      return { url: 'http://keycloak.teste/auth?state=e1', verificador: 'v1', estado: 'e1' };
    },
    async concluirLogin(url, verificador, estado) {
      chamadas.push({ url: url.href, verificador, estado });
      return { accessToken, refreshToken: 'refresh', expiraEm: Math.floor(Date.now() / 1000) + 300 };
    },
  };
  return { oidc, chamadas };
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
    res.write('event:done\ndata:{}\n\n');
    res.end();
  });
  await new Promise<void>((r) => servidor.listen(0, '127.0.0.1', r));
  const { port } = servidor.address() as AddressInfo;
  return { url: `http://127.0.0.1:${port}`, requisicoes, fechar: () => servidor.close() };
}

/** Valor do cookie de sessão num header set-cookie. */
export function cookieDeSessao(setCookie: string | string[] | undefined): string {
  const linha = [setCookie ?? []].flat().find((c) => c.startsWith('sessao='));
  if (!linha) throw new Error('sem cookie de sessão');
  return linha.split(';')[0]!;
}
