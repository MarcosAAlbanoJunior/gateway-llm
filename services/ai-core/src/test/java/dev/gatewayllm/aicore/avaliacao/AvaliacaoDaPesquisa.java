package dev.gatewayllm.aicore.avaliacao;

import dev.gatewayllm.aicore.application.AlcanceDaPergunta;
import dev.gatewayllm.aicore.application.LimitesDaPesquisa;
import dev.gatewayllm.aicore.application.OrigemDaResposta;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.io.IOException;
import java.nio.file.Files;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mede as perguntas que precisam de vários trechos (ADR-0026). Roda como a {@link AvaliacaoDaDivisao}; o CLAUDE.md
 * diz como. Leia as respostas na saída de erro: os itens são achados por expressões regulares.
 */
class AvaliacaoDaPesquisa {

    record Opcao(String nome, int topK, int buscas, Boolean sempreAmpla) {}

    /** Conta os itens esperados de {@code eval/lists.jsonl} que saem na resposta, em cada forma de pesquisar. */
    @Test
    void itens() throws IOException {
        var opcoes = List.of(
                new Opcao("uma busca, 4 trechos", 4, 1, false),
                new Opcao("uma busca, 12 trechos", 12, 1, false),
                new Opcao("documento inteiro, sempre", 4, 2, true),
                new Opcao("em uso", 4, 2, null));
        System.out.println("| Forma | Itens certos | Com a fonte na tela | Itens faltantes | Respostas com item errado | Segundos | Tokens de entrada |");
        System.out.println("|---|---|---|---|---|---|---|");
        for (Opcao o : opcoes) {
            var bancada = new Bancada(o.topK(), new LimitesDaPesquisa(o.buscas(), 12, Duration.ofSeconds(30)));
            AlcanceDaPergunta alcance = o.sempreAmpla() == null ? bancada.alcance : (perfil, pergunta) -> o.sempreAmpla();
            var conversar = bancada.conversar((perfil, anteriores, p) -> Optional.empty(), alcance);
            int certos = 0, comFonte = 0, faltantes = 0, errados = 0, respostas = 0;
            long tokens = 0;
            long inicio = System.nanoTime();
            for (JsonNode caso : linhas("lists.jsonl", bancada.parte)) {
                for (int i = 0; i < bancada.repeticoes; i++) {
                    var texto = new StringBuilder();
                    var resultado = conversar.executar(
                            new Solicitante("avaliacao", Perfil.ANALISTA), List.of(), caso.get("question").asString(), texto::append);
                    respostas++;
                    tokens += resultado.uso().tokensDeEntrada();
                    String simples = simples(texto.toString());
                    var faltas = new ArrayList<String>();
                    caso.get("expected_items").properties().forEach(item -> {
                        if (resultado.origem() != OrigemDaResposta.DOCUMENTOS
                                || !Pattern.compile(item.getValue().asString()).matcher(simples).find()) {
                            faltas.add(item.getKey());
                        }
                    });
                    boolean errada = caso.has("wrong") && Pattern.compile(caso.get("wrong").asString()).matcher(simples).find();
                    for (var item : caso.get("expected_items").properties()) {
                        var padrao = Pattern.compile(item.getValue().asString());
                        comFonte += !faltas.contains(item.getKey())
                                && resultado.fontes().stream().anyMatch(f -> padrao.matcher(simples(f.trecho())).find()) ? 1 : 0;
                    }
                    certos += caso.get("expected_items").size() - faltas.size();
                    faltantes += faltas.size();
                    errados += errada ? 1 : 0;
                    if (i == 0) {
                        System.err.printf("[%s] %s | %s, %d fontes | falta %s%s | %s%n", o.nome(), caso.get("question").asString(),
                                resultado.origem(), resultado.fontes().size(), faltas, errada ? " | item errado" : "",
                                AvaliacaoDaDivisao.semEspacosRepetidos(bancada.ultimaResposta));
                    }
                }
            }
            System.out.printf(Locale.ROOT, "| %s | %d | %d | %d | %d de %d | %.1f | %d |%n", o.nome(), certos, comFonte, faltantes, errados,
                    respostas, (System.nanoTime() - inicio) / 1e9 / respostas, tokens / respostas);
        }
    }

    /** Conta as perguntas de {@code eval/breadth.jsonl} que o modelo reconhece como amplas. */
    @Test
    void alcance() throws IOException {
        var bancada = new Bancada();
        int amplas = 0, reconhecidas = 0, simples = 0, aMais = 0;
        for (JsonNode caso : linhas("breadth.jsonl", bancada.parte)) {
            boolean esperada = caso.get("broad").asBoolean();
            boolean ampla = bancada.alcance.ampla(Perfil.ANALISTA, caso.get("question").asString());
            amplas += esperada ? 1 : 0;
            reconhecidas += esperada && ampla ? 1 : 0;
            simples += esperada ? 0 : 1;
            aMais += !esperada && ampla ? 1 : 0;
            if (esperada != ampla) {
                System.err.printf("[%s] %s%n", esperada ? "ampla não reconhecida" : "simples tida como ampla", caso.get("question").asString());
            }
        }
        System.out.printf("| Amplas reconhecidas | Simples tidas como amplas |%n|---|---|%n| %d de %d | %d de %d |%n",
                reconhecidas, amplas, aMais, simples);
    }

    private static String simples(String texto) {
        return Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    private static List<JsonNode> linhas(String arquivo, String parte) throws IOException {
        var json = JsonMapper.builder().build();
        var linhas = new ArrayList<JsonNode>();
        for (String linha : Files.readAllLines(AvaliacaoDaDivisao.EVAL.resolve(arquivo))) {
            JsonNode no = json.readTree(linha);
            if (no.get("split").asString().equals(parte)) {
                linhas.add(no);
            }
        }
        return linhas;
    }
}
