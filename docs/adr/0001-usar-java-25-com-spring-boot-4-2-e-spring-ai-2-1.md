---
id: ADR-0001
title: Usar Java 25 com Spring Boot 4.2 e Spring AI 2.1 no ai-core, via Maven Wrapper
status: Aceito
date: 2026-12-14
summary: Java 25 (LTS), Spring Boot 4.2.0 e Spring AI 2.1.0, com build sempre por ./mvnw. LTS porque é o que bancos rodam; Java 27 não é LTS.
modules: [ai-core]
---

# 0001. Usar Java 25 com Spring Boot 4.2 e Spring AI 2.1 no ai-core, via Maven Wrapper

## Contexto
O ai-core é o núcleo do sistema. Em dez/2026 o Java 27 existe, mas não é LTS e só recebe atualizações
até mar/2027. A próxima LTS é o Java 29, prevista para set/2027. Ambientes corporativos (o alvo de
estudo) rodam LTS. Spring Boot 4.2.0 aceita Java 17 a 27, e o Spring AI 2.1.0 compila sobre o Boot
4.2.0 (ver `docs/research/2026-12-14-versoes-da-stack.md`). A máquina de desenvolvimento não tem Maven.

## Decisão
Java 25, Spring Boot 4.2.0 e Spring AI 2.1.0. O projeto é gerado pelo Spring Initializr com Maven
Wrapper, e o CI, o Dockerfile e os desenvolvedores usam `./mvnw`, nunca um `mvn` do sistema. Imagem
base `eclipse-temurin:25-jre`.

## Alternativas consideradas
- **Java 27:** mais recente, mas sem LTS; obrigaria a migrar em 2027. Perdeu pela política de LTS.
- **Spring Boot 4.1 + Spring AI 2.0.3:** par com compatibilidade declarada na documentação, mas mais
  antigo. Fica como plano B se o par 4.2/2.1 falhar no primeiro build.
- **Maven instalado no sistema:** versão do build passa a depender da máquina.

## Consequências
- Versões de Java e do Maven fixadas no repositório. Trocar de Java é mudar `java.version` no
  `pom.xml` e a imagem base.
- A compatibilidade Spring AI 2.1 com Boot 4.2 não está declarada na documentação; o primeiro build
  confirma.

## Como validar
`./mvnw verify` passa no CI com `java.version` 25 e Boot 4.2.0.
