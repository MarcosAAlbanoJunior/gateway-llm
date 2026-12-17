package dev.gatewayllm.aicore.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmAssuntoDaPergunta;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmClassificador;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmEmbeddings;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmModeloDeChat;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmPropriedades;
import dev.gatewayllm.aicore.adapter.out.texto.DivisorPorEstrutura;
import dev.gatewayllm.aicore.application.Conversar;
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
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Passa as mensagens de {@code eval/kinds.jsonl} pelo caso de uso, com os modelos reais do LiteLLM, e conta
 * a origem da resposta por tipo esperado (ADR-0023). O erro grave é
 * uma pergunta da empresa respondida como geral. Roda como a {@link AvaliacaoDaDivisao}; o CLAUDE.md diz como.
 * A saída de erro traz cada resposta, para ler.
 */
class AvaliacaoDoTipo {

    record Caso(List<Troca> anteriores, String pergunta, String tipo) {}

    @Test
    void medir() throws IOException {
        var ambiente = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(ambiente);
        String chave = Objects.requireNonNull(System.getenv("LITELLM_KEY_ANALISTA"), "carregue o .env");
        var props = new LiteLlmPropriedades(
                System.getenv().getOrDefault("LITELLM_URL", "http://localhost:4000"), "chat", "embedding", chave,
                "nao-usada", System.getenv("LITELLM_KEY_INGESTAO"),
                Objects.requireNonNull(System.getenv("EMBEDDING_QUERY_PREFIX")),
                Objects.requireNonNull(System.getenv("EMBEDDING_DOCUMENT_PREFIX")), 0);
        var embeddings = LiteLlmEmbeddings.criar(
                props, Integer.parseInt(System.getenv().getOrDefault("EMBEDDING_DIMENSION", "768")), ObservationRegistry.NOOP);
        var trechos = new ArrayList<AvaliacaoDaDivisao.Trecho>();
        for (var d : AvaliacaoDaDivisao.documentos().entrySet()) {
            for (String pedaco : new DivisorPorEstrutura(200).dividir(d.getValue())) {
                trechos.add(new AvaliacaoDaDivisao.Trecho(d.getKey(), pedaco, embeddings.daIngestao().embed(pedaco)));
            }
        }
        var modelo = LiteLlmModeloDeChat.criar(props, ObservationRegistry.NOOP, Map::of);
        var assuntos = LiteLlmAssuntoDaPergunta.criar(props, ObservationRegistry.NOOP, Map::of);
        var classificador = LiteLlmClassificador.criar(props, ObservationRegistry.NOOP, Map::of);
        var parametros = new ParametrosDoRag(
                AvaliacaoDaDivisao.TOP_K, Double.parseDouble(System.getenv("RAG_MIN_SCORE")), "avaliacao",
                ambiente.getRequiredProperty("gateway.rag.instrucoes"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-gerais"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-com-sinal"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-sem-base"));
        int repeticoes = Integer.parseInt(System.getenv().getOrDefault("EVAL_REPEAT", "3"));

        Map<String, Map<String, Integer>> contagem = new TreeMap<>();
        for (Caso c : casos(System.getenv().getOrDefault("EVAL_SPLIT", "check"))) {
            var conversar = new Conversar(modelo, (perfil, pergunta, grupos, topK) -> {
                float[] vetor = embeddings.doPerfil(perfil).embed(pergunta);
                return trechos.stream()
                        .map(t -> new Fonte(t.documento(), t.documento(), trechos.indexOf(t),
                                AvaliacaoDaDivisao.cosseno(vetor, t.vetor()), t.texto()))
                        .sorted(Comparator.comparingDouble(Fonte::score).reversed()).limit(topK).toList();
            }, assuntos, classificador, parametros);
            for (int i = 0; i < repeticoes; i++) {
                var resposta = new StringBuilder();
                var resultado = conversar.executar(
                        new Solicitante("avaliacao", Perfil.ANALISTA), c.anteriores(), c.pergunta(), resposta::append);
                contagem.computeIfAbsent(c.tipo() + " | " + resultado.origem(), t -> new TreeMap<>())
                        .merge(c.pergunta(), 1, Integer::sum);
                if (i == 0) {
                    double melhor = resultado.fontes().stream().mapToDouble(Fonte::score).max().orElse(0);
                    System.err.printf("[%s] %s | assunto: %s | %s, %.2f | %s%n", c.tipo(), c.pergunta(),
                            resultado.assunto().orElse("-"), resultado.origem(), melhor,
                            AvaliacaoDaDivisao.semEspacosRepetidos(resposta.toString()));
                }
            }
        }
        System.out.println("| Tipo esperado | Origem | Respostas | Mensagens |\n|---|---|---|---|");
        contagem.forEach((chaveDaLinha, mensagens) -> System.out.printf("| %s | %d | %s |%n",
                chaveDaLinha, mensagens.values().stream().mapToInt(n -> n).sum(), String.join("; ", mensagens.keySet())));
    }

    private static List<Caso> casos(String parte) throws IOException {
        var json = JsonMapper.builder().build();
        var casos = new ArrayList<Caso>();
        for (String linha : Files.readAllLines(AvaliacaoDaDivisao.EVAL.resolve("kinds.jsonl"))) {
            JsonNode no = json.readTree(linha);
            if (!no.get("split").asString().equals(parte)) {
                continue;
            }
            var anteriores = new ArrayList<Troca>();
            no.path("history").forEach(t -> anteriores.add(new Troca(
                    t.get("question").asString(), t.get("answer").asString(), !t.get("origin").asString().equals("general"))));
            casos.add(new Caso(anteriores, no.get("question").asString(), no.get("kind").asString()));
        }
        assertThat(casos).as("nenhuma mensagem na parte " + parte).isNotEmpty();
        return casos;
    }
}
