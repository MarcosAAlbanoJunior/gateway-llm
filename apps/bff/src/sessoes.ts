import { randomBytes } from 'node:crypto';

/** Tokens do usuário. Ficam só no servidor; o browser recebe só o id da sessão (ADR-0008). */
export interface Tokens {
  accessToken: string;
  refreshToken?: string;
  idToken?: string;
  /** Instante (epoch em segundos) em que o access token expira. */
  expiraEm: number;
  /** Quem está logado, só para exibição. Quem decide o acesso é o ai-core, pelo token (ADR-0009). */
  usuario: Usuario;
}

export interface Usuario {
  nome: string;
  perfil: string | null;
}

export interface Sessao {
  /** Login em andamento: o verificador PKCE e o state, até o callback. */
  login?: { verificador: string; estado: string };
  tokens?: Tokens;
  /** Renovação em andamento, para que requisições simultâneas não gastem o refresh token duas vezes. */
  renovando?: Promise<Tokens>;
}

/**
 * Sessões em memória, indexadas por um id aleatório de 256 bits. Reiniciar o BFF desloga todo
 * mundo, o que basta nesta fase.
 */
export class Sessoes {
  readonly #porId = new Map<string, Sessao>();

  criar(sessao: Sessao): string {
    const id = randomBytes(32).toString('base64url');
    this.#porId.set(id, sessao);
    return id;
  }

  obter(id: string | undefined): Sessao | undefined {
    return id ? this.#porId.get(id) : undefined;
  }

  apagar(id: string | undefined): void {
    if (id) this.#porId.delete(id);
  }
}
