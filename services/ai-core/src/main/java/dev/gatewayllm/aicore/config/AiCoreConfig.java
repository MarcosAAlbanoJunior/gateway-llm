package dev.gatewayllm.aicore.config;

import dev.gatewayllm.aicore.adapter.in.web.ValidadorDeJwt;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmAlcance;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmAssuntoDaPergunta;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmClassificador;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmEmbeddings;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmModeloDeChat;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmPropriedades;
import dev.gatewayllm.aicore.adapter.out.pgvector.PgVectorTrechos;
import dev.gatewayllm.aicore.adapter.out.texto.DivisorPorEstrutura;
import dev.gatewayllm.aicore.adapter.out.texto.ExtratorTika;
import dev.gatewayllm.aicore.application.AlcanceDaPergunta;
import dev.gatewayllm.aicore.application.AssuntoDaPergunta;
import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.application.ClassificadorDePergunta;
import dev.gatewayllm.aicore.application.Conversar;
import dev.gatewayllm.aicore.application.DivisorDeTexto;
import dev.gatewayllm.aicore.application.ExtratorDeTexto;
import dev.gatewayllm.aicore.application.IngerirDocumento;
import dev.gatewayllm.aicore.application.LimitesDaPesquisa;
import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.application.ParametrosDoRag;
import dev.gatewayllm.aicore.application.RepositorioDeTrechos;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.SpanExporters;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/** Liga os adapters ao núcleo. O núcleo não conhece Spring; só esta classe monta as peças. */
@Configuration
@EnableConfigurationProperties({LiteLlmPropriedades.class, SegurancaPropriedades.class, RagPropriedades.class})
class AiCoreConfig {

    @Bean
    ModeloDeChat modeloDeChat(
            LiteLlmPropriedades props, ObservationRegistry observacoes, Tracer tracer, Propagator propagador) {
        return LiteLlmModeloDeChat.criar(props, observacoes, () -> cabecalhosDoTrace(tracer, propagador));
    }

    @Bean
    AssuntoDaPergunta assuntoDaPergunta(
            LiteLlmPropriedades props, ObservationRegistry observacoes, Tracer tracer, Propagator propagador) {
        return LiteLlmAssuntoDaPergunta.criar(props, observacoes, () -> cabecalhosDoTrace(tracer, propagador));
    }

    @Bean
    ClassificadorDePergunta classificadorDePergunta(
            LiteLlmPropriedades props, ObservationRegistry observacoes, Tracer tracer, Propagator propagador) {
        return LiteLlmClassificador.criar(props, observacoes, () -> cabecalhosDoTrace(tracer, propagador));
    }

    @Bean
    AlcanceDaPergunta alcanceDaPergunta(
            LiteLlmPropriedades props, ObservationRegistry observacoes, Tracer tracer, Propagator propagador) {
        return LiteLlmAlcance.criar(props, observacoes, () -> cabecalhosDoTrace(tracer, propagador));
    }

    private static Map<String, String> cabecalhosDoTrace(Tracer tracer, Propagator propagador) {
        var cabecalhos = new HashMap<String, String>();
        TraceContext atual = tracer.currentTraceContext().context();
        if (atual != null) {
            propagador.inject(atual, cabecalhos, Map::put);
        }
        return cabecalhos;
    }

    @Bean
    Conversar conversar(
            ModeloDeChat modelo,
            BuscaDeTrechos busca,
            AssuntoDaPergunta assunto,
            ClassificadorDePergunta classificador,
            AlcanceDaPergunta alcance,
            RagPropriedades rag) {
        return new Conversar(modelo, busca, assunto, classificador, alcance, new ParametrosDoRag(
                rag.topK(), rag.scoreMinimo(), rag.versaoDoPrompt(), rag.instrucoes(), rag.instrucoesGerais(),
                rag.instrucoesComSinal(), rag.instrucoesSemBase(),
                new LimitesDaPesquisa(rag.buscasPorPergunta(), rag.trechosPorPergunta(), rag.tempoDePesquisa())),
                Clock.systemUTC());
    }

    @Bean
    LiteLlmEmbeddings embeddings(LiteLlmPropriedades litellm, RagPropriedades rag, ObservationRegistry observacoes) {
        exigir(rag.modeloDeEmbedding(), "EMBEDDING_MODEL");
        exigir(litellm.prefixoDaPergunta(), "EMBEDDING_QUERY_PREFIX");
        exigir(litellm.prefixoDoTrecho(), "EMBEDDING_DOCUMENT_PREFIX");
        return LiteLlmEmbeddings.criar(litellm, rag.dimensaoDoEmbedding(), observacoes);
    }

    /** Um adapter só para as duas portas: grava (ingestão) e busca (chat) na mesma tabela. */
    @Bean
    PgVectorTrechos trechosNoPgvector(
            JdbcTemplate jdbc, RagPropriedades rag, LiteLlmPropriedades litellm, LiteLlmEmbeddings embeddings) {
        String etiqueta = etiquetaDoEmbedding(rag.modeloDeEmbedding(), litellm.prefixoDoTrecho());
        return new PgVectorTrechos(jdbc, rag.dimensaoDoEmbedding(), etiqueta, embeddings.daIngestao(), embeddings.porPerfil());
    }

    /**
     * Para uma propriedade de texto, o Spring não falha quando a variável não existe: entrega o próprio
     * placeholder. Aqui ele viraria prefixo ou etiqueta, e a busca pioraria sem dar erro (ADR-0018).
     */
    static void exigir(String valor, String variavel) {
        if (valor == null || valor.contains("${")) {
            throw new IllegalStateException("defina " + variavel + " no ambiente; os prefixos podem ser vazios");
        }
    }

    /** Identifica o que gerou o vetor de um trecho: o modelo e, se houver, o prefixo do trecho (ADR-0018). */
    static String etiquetaDoEmbedding(String modelo, String prefixoDoTrecho) {
        return prefixoDoTrecho.isEmpty() ? modelo : modelo + " [" + prefixoDoTrecho + "]";
    }

    /** Todo span sai do serviço por aqui, sem a mensagem das exceções. */
    @Bean
    SpanExporters exportadoresDeSpans(ObjectProvider<SpanExporter> exportadores) {
        return SpanExporters.of(exportadores.orderedStream().map(ExportadorSemMensagemDeErro::new).toList());
    }

    /** A checagem de saúde roda a cada poucos segundos; sem isto, encheria o Tempo de traces. */
    @Bean
    ObservationPredicate semTraceDaChecagemDeSaude() {
        return (nome, contexto) -> !(contexto instanceof ServerRequestObservationContext http
                && http.getCarrier().getRequestURI().startsWith("/actuator"));
    }

    @Bean
    DivisorDeTexto divisorDeTexto(RagPropriedades rag) {
        return new DivisorPorEstrutura(rag.tokensPorTrecho());
    }

    @Bean
    ExtratorDeTexto extratorDeTexto() {
        return new ExtratorTika();
    }

    @Bean
    IngerirDocumento ingerirDocumento(ExtratorDeTexto extrator, DivisorDeTexto divisor, RepositorioDeTrechos repositorio) {
        return new IngerirDocumento(extrator, divisor, repositorio, Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    @Bean
    JwtDecoder jwtDecoder(SegurancaPropriedades props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(props.jwkSetUri()).build();
        decoder.setJwtValidator(ValidadorDeJwt.para(props.emissor(), props.audiencia()));
        return decoder;
    }

    @Bean
    SecurityFilterChain seguranca(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(a -> a
                        // O SSE termina num dispatch assíncrono da mesma requisição, já autenticada.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/actuator/health/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }
}
