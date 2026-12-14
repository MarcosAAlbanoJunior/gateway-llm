---
id: RES-2026-12-14-versoes-da-stack
title: Quais versões de Node, Spring Boot e Spring AI usar com Java 25 (dez/2026)?
status: Concluída
summary: Node 26 é Active LTS desde 2026-10-28 (24 está em Maintenance). Spring Boot 4.2.0 aceita Java 17 a 27. Spring AI 2.1.0 compila sobre Boot 4.2.0 e traz OpenAI-compatível, pgvector, Tika e @McpTool.
---

# Quais versões de Node, Spring Boot e Spring AI usar com Java 25 (dez/2026)?

Decide: a linha 2 da SPEC (§2) e o ADR de versões da stack.

## Resposta curta

Use Node 26 (Active LTS; a 26.15.0 saiu em 2026-12-07), Spring Boot 4.2.0 e Spring AI 2.1.0 com
Java 25. O Spring AI 2.1.0 é compilado sobre o Boot 4.2.0, e a doc publicada só afirma que a linha
2.0.x é compatível com Boot 4.0/4.1. Gerar o projeto pelo Spring Initializr fixa um par compatível.

## Opções

| Critério | Node 24 | Node 26 |
|---|---|---|
| Fase em 2026-12 | Maintenance LTS (desde 2026-10-20) | Active LTS (desde 2026-10-28) |
| Fim de suporte | 2028-04-30 | 2029-04-30 |
| Último release | 24.24.0 (2026-12-07) | 26.15.0 (2026-12-07) |

| Par Spring | Java 25 | Observação |
|---|---|---|
| Boot 4.1.x + Spring AI 2.0.3 | sim | par declarado na doc do Spring AI |
| Boot 4.2.0 + Spring AI 2.1.0 | sim | 2.1.0 compila sobre Boot 4.2.0; mais novo |

## Evidências

- Calendário do Node: v24 LTS em 2025-10-28, Maintenance em 2026-10-20, fim em 2028-04-30; v26 LTS
  em 2026-10-28, Maintenance em 2027-10-20, fim em 2029-04-30.
  https://raw.githubusercontent.com/nodejs/Release/main/schedule.json
- Últimos releases: v26.15.0 e v24.24.0, ambos de 2026-12-07 e marcados como LTS (Lithium, Krypton).
  https://nodejs.org/dist/index.json
- Spring Boot: último release 4.2.0 no Maven Central. "Spring Boot 4.2.0 requires at least Java 17
  and is compatible with versions up to and including Java 27", e exige Maven 3.6.3+.
  https://repo1.maven.org/maven2/org/springframework/boot/spring-boot/maven-metadata.xml,
  https://docs.spring.io/spring-boot/system-requirements.html
- Spring AI: último release 2.1.0 (2026-11-20), com 2.0.3 publicado no mesmo dia. O `pom.xml` da tag
  v2.1.0 declara `spring-boot.version` 4.2.0 e `java.version` 17. A doc diz "Spring AI 2.0.x supports
  Spring Boot 4.0.x and 4.1.x".
  https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml,
  https://github.com/spring-projects/spring-ai/releases,
  https://raw.githubusercontent.com/spring-projects/spring-ai/v2.1.0/pom.xml,
  https://docs.spring.io/spring-ai/reference/getting-started.html
- O BOM 2.1.0 tem `spring-ai-starter-model-openai`, `spring-ai-starter-vector-store-pgvector`,
  `spring-ai-tika-document-reader`, `spring-ai-starter-mcp-server-webmvc` e `spring-ai-mcp-annotations`.
  https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/2.1.0/spring-ai-bom-2.1.0.pom
- `@McpTool` existe em `org.springframework.ai.mcp.annotation.McpTool`, dentro de
  `spring-ai-mcp-annotations-2.1.0.jar`. Verificado listando o jar.
- LiteLLM como cliente OpenAI-compatível: o modelo OpenAI usa `spring.ai.openai.base-url` e
  `spring.ai.openai.api-key`, e a doc cita explicitamente servidores OpenAI-compatíveis.
  https://docs.spring.io/spring-ai/reference/api/chat/openai-chat.html

## Incertezas

- A doc não declara explicitamente a matriz de compatibilidade do Spring AI 2.1.x com o Boot 4.2.x.
  Para confirmar, gere o ai-core no Spring Initializr com Boot 4.2.0 e confira a versão do Spring AI
  que ele escolhe. Depois rode `./mvnw verify` num contexto mínimo.
- Não verifiquei rodando que Spring AI 2.1 + Java 25 sobe, porque não há Maven nesta máquina. O
  primeiro `./mvnw verify` confirma.
