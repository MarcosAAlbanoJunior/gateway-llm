# bff

Login OIDC com o Keycloak (cliente confidential `bff`, Authorization Code + PKCE), sessão em cookie
`httpOnly; Secure; SameSite=Lax` com os tokens só no servidor (ADR-0008), o build do web na mesma
origem e `POST /api/chat` repassando o SSE do ai-core sem interpretá-lo (ADR-0013). Fastify com
TypeScript, rodado direto pelo Node 26.

```sh
npm test -w apps/bff         # testes (node --test)
npm run build -w apps/bff    # typecheck
npm start                    # na raiz; porta 3000
```

| Variável | Padrão | Para quê |
|---|---|---|
| `KC_BFF_CLIENT_SECRET` | (obrigatória) | Segredo do cliente `bff` |
| `KEYCLOAK_ISSUER` | `http://localhost:8080/realms/gateway-llm` | Emissor esperado (e discovery, se não houver a próxima) |
| `KEYCLOAK_DISCOVERY_URL` | (vazia) | Discovery por outro host, como `keycloak:8080` no compose |
| `BFF_URL_PUBLICA` | `http://localhost:3000` | Origem pública; o callback é `/api/auth/callback` |
| `AI_CORE_URL` | `http://localhost:8090` | ai-core |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://localhost:4318` | Collector (traces) |
| `WEB_DIST` | `../web/dist` | Build do web servido em `/` |
| `BFF_HOST`, `PORT` | `127.0.0.1`, `3000` | Onde escutar |
