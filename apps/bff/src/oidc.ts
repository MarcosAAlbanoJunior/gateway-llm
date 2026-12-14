import * as client from 'openid-client';
import type { Tokens, Usuario } from './sessoes.ts';

/** O que o BFF precisa do Keycloak. A interface deixa os testes trocarem o Keycloak por um dublê. */
export interface Oidc {
  /** URL de autorização com PKCE (S256) e state, mais o que guardar na sessão até o callback. */
  iniciarLogin(): Promise<{ url: string; verificador: string; estado: string }>;
  /** Troca o código do callback pelos tokens, conferindo state e PKCE. */
  concluirLogin(urlDoCallback: URL, verificador: string, estado: string): Promise<Tokens>;
  /** Novo access token pelo refresh token. Lança se o Keycloak recusar. */
  renovar(refreshToken: string): Promise<Tokens>;
  /** URL de end-session do Keycloak, que volta para a página inicial do BFF. */
  urlDeLogout(idToken: string | undefined): string;
}

export interface ConfigOidc {
  emissor: string;
  clientId: string;
  clientSecret: string;
  redirectUri: string;
  /** Para onde o Keycloak volta depois do logout; precisa estar no realm. */
  postLogoutRedirectUri: string;
  /**
   * Discovery num host diferente do emissor, como dentro do compose (keycloak:8080, enquanto o
   * emissor é localhost:8080). O emissor do documento ainda precisa ser {@link emissor}.
   */
  urlDeDescoberta?: string;
}

/** Cliente confidential do Keycloak, Authorization Code + PKCE (ADR-0008). */
export async function criarOidc(cfg: ConfigOidc): Promise<Oidc> {
  const emissor = new URL(cfg.emissor);
  const config = cfg.urlDeDescoberta
    ? await configuracaoPorDescobertaInterna(cfg)
    : await client.discovery(emissor, cfg.clientId, cfg.clientSecret);
  // Keycloak local em http; em produção seria https.
  if (emissor.protocol === 'http:' || new URL(cfg.urlDeDescoberta ?? cfg.emissor).protocol === 'http:') {
    client.allowInsecureRequests(config);
  }

  return {
    async iniciarLogin() {
      const verificador = client.randomPKCECodeVerifier();
      const estado = client.randomState();
      const url = client.buildAuthorizationUrl(config, {
        redirect_uri: cfg.redirectUri,
        scope: 'openid',
        code_challenge: await client.calculatePKCECodeChallenge(verificador),
        code_challenge_method: 'S256',
        state: estado,
      });
      return { url: url.href, verificador, estado };
    },

    async concluirLogin(urlDoCallback, verificador, estado) {
      const resposta = await client.authorizationCodeGrant(config, urlDoCallback, {
        pkceCodeVerifier: verificador,
        expectedState: estado,
      });
      return paraTokens(resposta);
    },

    async renovar(refreshToken) {
      return paraTokens(await client.refreshTokenGrant(config, refreshToken));
    },

    urlDeLogout(idToken) {
      const parametros: Record<string, string> = { post_logout_redirect_uri: cfg.postLogoutRedirectUri };
      if (idToken) parametros.id_token_hint = idToken;
      return client.buildEndSessionUrl(config, parametros).href;
    },
  };
}

/**
 * O client.discovery exige que o emissor seja o host consultado. Aqui o documento vem do host
 * interno, e o emissor (o iss dos tokens) é o público: confere à mão e monta a configuração.
 */
async function configuracaoPorDescobertaInterna(cfg: ConfigOidc): Promise<client.Configuration> {
  const resposta = await fetch(cfg.urlDeDescoberta!);
  if (!resposta.ok) {
    throw new Error(`discovery do OIDC respondeu ${resposta.status}`);
  }
  const metadados = (await resposta.json()) as client.ServerMetadata;
  if (metadados.issuer !== cfg.emissor) {
    throw new Error(`emissor inesperado na discovery: ${metadados.issuer} (esperado ${cfg.emissor})`);
  }
  return new client.Configuration(metadados, cfg.clientId, cfg.clientSecret);
}

const PERFIS = ['analista', 'gestor'];

function paraTokens(r: client.TokenEndpointResponse): Tokens {
  return {
    accessToken: r.access_token,
    refreshToken: r.refresh_token,
    idToken: r.id_token,
    expiraEm: Math.floor(Date.now() / 1000) + (r.expires_in ?? 60),
    usuario: usuarioDoToken(r.access_token),
  };
}

/**
 * Nome e perfil para exibição, lidos do access token que acabou de vir do token endpoint. Sem
 * validar a assinatura: não serve para decidir acesso, isso é do ai-core.
 */
function usuarioDoToken(accessToken: string): Usuario {
  const payload = JSON.parse(Buffer.from(accessToken.split('.')[1] ?? '', 'base64url').toString('utf8') || '{}');
  const papeis: unknown[] = payload.realm_access?.roles ?? [];
  const perfis = PERFIS.filter((p) => papeis.includes(p));
  return { nome: String(payload.preferred_username ?? payload.sub ?? ''), perfil: perfis.length === 1 ? perfis[0]! : null };
}
