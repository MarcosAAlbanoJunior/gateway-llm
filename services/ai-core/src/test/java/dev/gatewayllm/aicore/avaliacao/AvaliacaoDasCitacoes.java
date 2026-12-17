package dev.gatewayllm.aicore.avaliacao;

import dev.gatewayllm.aicore.application.OrigemDaResposta;
import dev.gatewayllm.aicore.application.Troca;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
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
        var bancada = new Bancada();
        int respostas = 0, semCitacao = 0, comInexistente = 0, comOCerto = 0, fontesNaTela = 0, trechosNoContexto = 0;
        for (Caso c : casos(bancada.parte)) {
            var conversar = bancada.conversar((perfil, anteriores, p) -> Optional.ofNullable(c.assunto()));
            for (int i = 0; i < bancada.repeticoes; i++) {
                var resultado = conversar.executar(new Solicitante("avaliacao", Perfil.ANALISTA),
                        c.assunto() == null ? List.of() : List.of(new Troca("a", "b")), c.pergunta(), t -> {});
                if (resultado.origem() != OrigemDaResposta.DOCUMENTOS) {
                    continue;
                }
                // Com o documento inteiro, o contexto leva também trechos abaixo do score mínimo.
                int noContexto = Math.max(resultado.fontes().size(), (int) resultado.recuperados().stream()
                        .filter(f -> f.score() >= bancada.corte || resultado.recuperados().size() > AvaliacaoDaDivisao.TOP_K).count());
                var citados = CITACAO.matcher(bancada.ultimaResposta).results().map(n -> Integer.parseInt(n.group(1))).toList();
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
                            c.pergunta(), AvaliacaoDaDivisao.semEspacosRepetidos(bancada.ultimaResposta));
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
