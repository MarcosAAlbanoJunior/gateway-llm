/** Sessão ausente ou expirada: o BFF respondeu 401 e o caminho é o login. */
export class SemSessao extends Error {
  constructor() {
    super('sem sessão');
  }
}

/** Quem está logado, para exibição (GET /api/me). */
export interface Usuario {
  nome: string;
  perfil: string | null;
}

/** Confere a resposta de uma rota /api: 401 vira SemSessao, outro erro vira Error. */
export function conferir(resposta: Response): Response {
  if (resposta.status === 401) throw new SemSessao();
  if (!resposta.ok) throw new Error(`o servidor respondeu ${resposta.status}`);
  return resposta;
}

export async function buscarUsuario(): Promise<Usuario> {
  return (await conferir(await fetch('/api/me')).json()) as Usuario;
}

/** Encerra a sessão no BFF e devolve para onde o browser segue (o end-session do Keycloak). */
export async function sair(): Promise<string> {
  const corpo = (await conferir(await fetch('/api/auth/logout', { method: 'POST' })).json()) as { redirectTo: string };
  return corpo.redirectTo;
}
