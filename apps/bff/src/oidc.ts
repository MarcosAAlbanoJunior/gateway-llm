import * as client from 'openid-client';
import type { Tokens } from './sessoes.ts';

/** O que o BFF precisa do Keycloak. A interface deixa os testes trocarem o Keycloak por um dublê. */
export interface Oidc {
  /** URL de autorização com PKCE (S256) e state, mais o que guardar na sessão até o callback. */
  iniciarLogin(): Promise<{ url: string; verificador: string; estado: string }>;
  /** Troca o código do callback pelos tokens, conferindo state e PKCE. */
  concluirLogin(urlDoCallback: URL, verificador: string, estado: string): Promise<Tokens>;
}

export interface ConfigOidc {
  emissor: string;
  clientId: string;
  clientSecret: string;
  redirectUri: string;
}

/** Cliente confidential do Keycloak, Authorization Code + PKCE (ADR-0008). */
export async function criarOidc(cfg: ConfigOidc): Promise<Oidc> {
  const emissor = new URL(cfg.emissor);
  const config = await client.discovery(
    emissor,
    cfg.clientId,
    cfg.clientSecret,
    undefined,
    // Keycloak local em http; em produção o emissor seria https.
    emissor.protocol === 'http:' ? { execute: [client.allowInsecureRequests] } : undefined,
  );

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
  };
}

function paraTokens(r: client.TokenEndpointResponse): Tokens {
  return {
    accessToken: r.access_token,
    refreshToken: r.refresh_token,
    idToken: r.id_token,
    expiraEm: Math.floor(Date.now() / 1000) + (r.expires_in ?? 60),
  };
}
