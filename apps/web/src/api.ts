/** Sessão ausente ou expirada: o BFF respondeu 401 e o caminho é o login. */
export class SemSessao extends Error {
  constructor() {
    super('sem sessão');
  }
}

/**
 * Quem está logado (GET /api/me): o nome, para exibição, e o perfil e os grupos que o ai-core
 * calcula. O web não conhece a regra que liga perfil a grupos (ADR-0010).
 */
export interface Usuario {
  nome: string;
  perfil: string;
  grupos: string[];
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
