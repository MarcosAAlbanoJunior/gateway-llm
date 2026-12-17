package dev.gatewayllm.aicore.avaliacao;

import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmClassificador;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmEmbeddings;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmModeloDeChat;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmPropriedades;
import dev.gatewayllm.aicore.adapter.out.texto.DivisorPorEstrutura;
import dev.gatewayllm.aicore.application.BuscaDeTrechos;
import dev.gatewayllm.aicore.application.Conversar;
import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.application.OrigemDaResposta;
import dev.gatewayllm.aicore.application.ParametrosDoRag;
import dev.gatewayllm.aicore.application.Troca;
import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.json.JsonMapper;

/**
 * Passa as perguntas com resposta nos documentos pelo fluxo inteiro e conta as respostas sem citação, as que citam
 * uma fonte que não existe e as que mostram na tela o trecho com a resposta (ADR-0025). Roda como a
 * {@link AvaliacaoDaDivisao}; o CLAUDE.md diz como.
 */
class AvaliacaoDasCitacoes {

    private static final Pattern CITACAO = Pattern.compile("\\[(\\d{1,4})]");

    record Caso(String pergunta, String assunto, String frase) {}

    @Test
    void medir() throws IOException {
        var ambiente = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(ambiente);
        String chave = Objects.requireNonNull(System.getenv("LITELLM_KEY_ANALISTA"), "carregue o .env");
        var props = new LiteLlmPropriedades(System.getenv().getOrDefault("LITELLM_URL", "http://localhost:4000"), "chat", "embedding",
                chave, "nao-usada", System.getenv("LITELLM_KEY_INGESTAO"),
                System.getenv("EMBEDDING_QUERY_PREFIX"), System.getenv("EMBEDDING_DOCUMENT_PREFIX"), 0);
        var embeddings = LiteLlmEmbeddings.criar(
                props, Integer.parseInt(System.getenv().getOrDefault("EMBEDDING_DIMENSION", "768")), ObservationRegistry.NOOP);
        var trechos = new ArrayList<AvaliacaoDaDivisao.Trecho>();
        for (var d : AvaliacaoDaDivisao.documentos().entrySet()) {
            for (String pedaco : new DivisorPorEstrutura(200).dividir(d.getValue())) {
                trechos.add(new AvaliacaoDaDivisao.Trecho(d.getKey(), pedaco, embeddings.daIngestao().embed(pedaco)));
            }
        }
        var modelo = LiteLlmModeloDeChat.criar(props, ObservationRegistry.NOOP, Map::of);
        var bruta = new AtomicReference<>("");
        ModeloDeChat gravado = (perfil, instrucoes, pergunta, aoReceber) -> {
            var texto = new StringBuilder();
            var resposta = modelo.responder(perfil, instrucoes, pergunta, t -> {
                texto.append(t);
                aoReceber.accept(t);
            });
            bruta.set(texto.toString());
            return resposta;
        };
        double corte = Double.parseDouble(System.getenv("RAG_MIN_SCORE"));
        BuscaDeTrechos busca = (perfil, pergunta, grupos, topK) -> {
            float[] vetor = embeddings.doPerfil(perfil).embed(pergunta);
            return trechos.stream()
                    .map(t -> new Fonte(t.documento(), t.documento(), trechos.indexOf(t),
                            AvaliacaoDaDivisao.cosseno(vetor, t.vetor()), t.texto()))
                    .sorted(Comparator.comparingDouble(Fonte::score).reversed()).limit(topK).toList();
        };
        var parametros = new ParametrosDoRag(AvaliacaoDaDivisao.TOP_K, corte, "avaliacao",
                ambiente.getRequiredProperty("gateway.rag.instrucoes"), ambiente.getRequiredProperty("gateway.rag.instrucoes-gerais"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-com-sinal"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-sem-base"));
        var classificador = LiteLlmClassificador.criar(props, ObservationRegistry.NOOP, Map::of);
        int repeticoes = Integer.parseInt(System.getenv().getOrDefault("EVAL_REPEAT", "3"));
        int respostas = 0, semCitacao = 0, comInexistente = 0, comOCerto = 0, fontesNaTela = 0, trechosNoContexto = 0;
        for (Caso c : casos(System.getenv().getOrDefault("EVAL_SPLIT", "check"))) {
            var conversar = new Conversar(gravado, busca, (perfil, anteriores, p) -> Optional.ofNullable(c.assunto()), classificador, parametros);
            for (int i = 0; i < repeticoes; i++) {
                var resultado = conversar.executar(new Solicitante("avaliacao", Perfil.ANALISTA),
                        c.assunto() == null ? List.of() : List.of(new Troca("a", "b")), c.pergunta(), t -> {});
                if (resultado.origem() != OrigemDaResposta.DOCUMENTOS) {
                    continue;
                }
                int noContexto = (int) resultado.recuperados().stream().filter(f -> f.score() >= corte).count();
                var citados = CITACAO.matcher(bruta.get()).results().map(n -> Integer.parseInt(n.group(1))).toList();
                boolean certo = resultado.fontes().stream()
                        .anyMatch(f -> AvaliacaoDaDivisao.semEspacosRepetidos(f.trecho()).contains(c.frase()));
                respostas++;
                semCitacao += citados.isEmpty() ? 1 : 0;
                comInexistente += citados.stream().anyMatch(n -> n < 1 || n > noContexto) ? 1 : 0;
                comOCerto += certo ? 1 : 0;
                fontesNaTela += resultado.fontes().size();
                trechosNoContexto += noContexto;
                if (citados.isEmpty() || !certo) {
                    System.err.printf("[%s%s] %s | %s%n", citados.isEmpty() ? "sem citação" : "citou", certo ? "" : ", fonte errada",
                            c.pergunta(), AvaliacaoDaDivisao.semEspacosRepetidos(bruta.get()));
                }
            }
        }
        System.out.println("| Respostas | Sem citação | Com citação inexistente | Com a fonte certa na tela | Fontes na tela | Trechos no contexto |");
        System.out.println("|---|---|---|---|---|---|");
        System.out.printf("| %d | %d | %d | %d | %d | %d |%n",
                respostas, semCitacao, comInexistente, comOCerto, fontesNaTela, trechosNoContexto);
    }

    private static List<Caso> casos(String parte) throws IOException {
        var json = JsonMapper.builder().build();
        var casos = new ArrayList<Caso>();
        for (String arquivo : List.of("answers.jsonl", "dataset.jsonl")) {
            for (String linha : Files.readAllLines(AvaliacaoDaDivisao.EVAL.resolve(arquivo))) {
                var no = json.readTree(linha);
                // O dataset.jsonl não tem partes: vale como conferência.
                String daLinha = no.has("split") ? no.get("split").asString() : "dataset";
                if (daLinha.equals(parte) && !no.path("expected_documents").isEmpty()) {
                    casos.add(new Caso(no.get("question").asString(),
                            no.has("subject") ? no.get("subject").asString() : null, no.get("expected_text").asString()));
                }
            }
        }
        return casos;
    }
}
