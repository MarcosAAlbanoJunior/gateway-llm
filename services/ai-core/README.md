# ai-core

Núcleo de IA do gateway-llm: valida o JWT do Keycloak (ADR-0009), resolve o perfil (ADR-0010) e
responde `POST /chat` em SSE chamando o modelo pelo LiteLLM com a chave virtual do perfil
(ADR-0003, ADR-0014). Java 25, Spring Boot 4.2 e Spring AI 2.1 (ADR-0001).

## Build e testes

```sh
./mvnw verify
```

## Rodar

Com o compose de pé e as variáveis do `.env` da raiz exportadas (`set -a; . ../../.env; set +a`):

```sh
./mvnw spring-boot:run   # porta 8090
```

| Variável | Padrão | Para quê |
|---|---|---|
| `LITELLM_URL` | `http://localhost:4000` | LiteLLM (sem `/v1`) |
| `LITELLM_KEY_ANALISTA`, `LITELLM_KEY_GESTOR` | (obrigatórias) | Chaves virtuais por perfil |
| `KEYCLOAK_ISSUER` | `http://localhost:8080/realms/gateway-llm` | `iss` exigido no token |
| `KEYCLOAK_JWKS_URI` | `<issuer>/protocol/openid-connect/certs` | Onde buscar as chaves públicas |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://localhost:4318` | Collector (traces) |
| `PORT` | `8090` | Porta HTTP |

## Pacotes

- `domain`: perfil e solicitante; Java puro.
- `application`: casos de uso e portas (`ModeloDeChat`); Java puro.
- `adapter.in.web`: `POST /chat` e a conversão do JWT em `Solicitante`.
- `adapter.out.litellm`: cliente do LiteLLM, um por chave virtual.
- `config`: monta as peças com Spring. Nada depende dele.

As regras ficam em `ArquiteturaTest` (ArchUnit).
