package dev.gatewayllm.aicore.adapter.in.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Sobe o servidor real sem Docker: chaves falsas do LiteLLM e o Flyway desligado. O pool de conexões
 * só abre conexão no primeiro uso, e os dublês das portas evitam esse uso; o banco real fica para os
 * testes {@code *IT} dos adapters.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "gateway.litellm.chave-analista=sk-teste",
            "gateway.litellm.chave-gestor=sk-teste",
            "gateway.litellm.chave-ingestao=sk-teste",
            "gateway.litellm.prefixo-da-pergunta=",
            "gateway.litellm.prefixo-do-trecho=",
            "gateway.rag.modelo-de-embedding=modelo-de-teste",
            "gateway.rag.score-minimo=0.5",
            "spring.datasource.password=teste",
            "spring.flyway.enabled=false",
            // Tracing ligado, mas sem exportar: o traceId do evento final vem do span da requisição.
            "management.tracing.export.enabled=false"
        })
@interface ServidorDeTeste {}
