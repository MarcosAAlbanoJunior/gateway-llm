package dev.gatewayllm.aicore.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmAssuntoDaPergunta;
import dev.gatewayllm.aicore.application.Troca;
import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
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
        var bancada = new Bancada();
        var conversar = bancada.conversar(LiteLlmAssuntoDaPergunta.criar(bancada.props, ObservationRegistry.NOOP, Map::of));

        Map<String, Map<String, Integer>> contagem = new TreeMap<>();
        for (Caso c : casos(bancada.parte)) {
            for (int i = 0; i < bancada.repeticoes; i++) {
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
