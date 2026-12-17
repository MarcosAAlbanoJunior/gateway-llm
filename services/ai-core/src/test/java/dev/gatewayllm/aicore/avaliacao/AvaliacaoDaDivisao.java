package dev.gatewayllm.aicore.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.adapter.out.litellm.LimitesDeTeste;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmEmbeddings;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmPropriedades;
import dev.gatewayllm.aicore.adapter.out.texto.DivisorPorEstrutura;
import dev.gatewayllm.aicore.adapter.out.texto.ExtratorTika;
import dev.gatewayllm.aicore.application.DivisorDeTexto;
import dev.gatewayllm.aicore.domain.MascaradorDePii;
import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compara formas de dividir os documentos de {@code eval/docs} com as perguntas de
 * {@code eval/dataset.jsonl}, pelos embeddings reais do LiteLLM. Precisa do compose de pé e das
 * variáveis do {@code .env}; por isso o nome não termina em Test e o {@code ./mvnw test} não a roda.
 * O CLAUDE.md diz como rodar.
 *
 * <p>Um trecho acerta quando é do documento esperado e contém a frase esperada inteira, o que vale
 * para qualquer divisão. A busca é por cosseno em memória, como a do pgvector sem o índice.
 *
 * <p>Para medir outro modelo de embedding, suba o LiteLLM com outro {@code EMBEDDING_MODEL} e
 * rode com a dimensão e os prefixos dele ({@code EMBEDDING_DIMENSION}, {@code EMBEDDING_QUERY_PREFIX} e
 * {@code EMBEDDING_DOCUMENT_PREFIX}).
 */
class AvaliacaoDaDivisao {

    static final Path EVAL = Path.of("../../eval");
    static final int TOP_K = 4;
    static final String EM_USO = "estrutura 200";

    /** {@code sinonimo}: a pergunta usa palavras diferentes das do documento. */
    record Pergunta(String texto, String documento, String frase, boolean sinonimo, float[] vetor) {
        boolean temResposta() {
            return documento != null;
        }
    }

    record Trecho(String documento, String texto, float[] vetor) {}

    @Test
    void comparar() throws IOException {
        String chave = System.getenv("LITELLM_KEY_INGESTAO");
        var modelos = LiteLlmEmbeddings.criar(
                        new LiteLlmPropriedades(
                                System.getenv().getOrDefault("LITELLM_URL", "http://localhost:4000"),
                                "chat", "embedding", chave, "nao-usada", chave,
                                obrigatoria("EMBEDDING_QUERY_PREFIX"),
                                obrigatoria("EMBEDDING_DOCUMENT_PREFIX"), 0, LimitesDeTeste.PADRAO),
                        Integer.parseInt(System.getenv().getOrDefault("EMBEDDING_DIMENSION", "768")), ObservationRegistry.NOOP);
        EmbeddingModel embeddings = modelos.daIngestao();
        Map<String, String> documentos = documentos();
        List<Pergunta> perguntas = perguntas(modelos.doPerfil(Perfil.ANALISTA));

        var divisores = new LinkedHashMap<String, DivisorDeTexto>();
        divisores.put("tokens 500/50", new DivisorPorTokens(500, 50));
        divisores.put("tokens 200/20", new DivisorPorTokens(200, 20));
        for (int teto : new int[] {500, 300, 200, 120}) {
            divisores.put("estrutura " + teto, new DivisorPorEstrutura(teto));
        }
        for (int percentil : new int[] {70, 80, 90}) {
            divisores.put("semântica p" + percentil, new DivisorSemantico(embeddings, 300, percentil));
        }

        System.out.println("| Divisão | Trechos | Recall@1 | Recall@4 | MRR"
                + " | Sinônimos: recall@1 / @4 | Com resposta: mín / p10 / mediana"
                + " | Sem resposta: mediana / máx | Separação | Contexto (caracteres) | Embeddings (s) |");
        System.out.println("|---|---|---|---|---|---|---|---|---|---|---|");
        var medidas = new LinkedHashMap<String, Medida>();
        for (var d : divisores.entrySet()) {
            Medida medida = medir(d.getKey(), d.getValue(), documentos, perguntas, embeddings);
            medidas.put(d.getKey(), medida);
            System.out.println(medida.linha());
        }

        // Para calibrar o RAG_MIN_SCORE com a divisão em uso.
        Medida emUso = medidas.get(EM_USO);
        System.out.println("\n| Corte (" + EM_USO + ") | Acertos no top-" + TOP_K + " que sobram | Sem resposta que passam |");
        System.out.println("|---|---|---|");
        // A faixa de scores muda com o modelo: vai do pior acerto ao melhor score sem resposta.
        int primeiro = (int) Math.floor(100 * emUso.acertos().stream().mapToDouble(a -> a).min().orElseThrow());
        int ultimo = (int) Math.ceil(100 * emUso.semResposta().getLast());
        for (int corte = primeiro; corte <= ultimo; corte++) {
            double c = corte / 100.0;
            System.out.printf(Locale.ROOT, "| %.2f | %d de %d | %d de %d |%n", c,
                    emUso.acertos().stream().filter(s -> s >= c).count(), emUso.acertos().size(),
                    emUso.semResposta().stream().filter(s -> s >= c).count(), emUso.semResposta().size());
        }
    }

    /** Linha da tabela, os scores dos trechos certos no top-k e o melhor score das perguntas sem resposta. */
    record Medida(String linha, List<Double> acertos, List<Double> semResposta) {}

    static Medida medir(
            String nome, DivisorDeTexto divisor, Map<String, String> documentos, List<Pergunta> perguntas, EmbeddingModel embeddings) {
        var trechos = new ArrayList<Trecho>();
        long nanos = 0;
        for (var documento : documentos.entrySet()) {
            for (String pedaco : divisor.dividir(documento.getValue())) {
                long inicio = System.nanoTime();
                float[] vetor = embeddings.embed(pedaco);
                nanos += System.nanoTime() - inicio;
                trechos.add(new Trecho(documento.getKey(), pedaco, vetor));
            }
        }
        assertThat(trechos).isNotEmpty();

        int acertosEm1 = 0;
        int acertosEmK = 0;
        int sinonimos = 0;
        int sinonimosEm1 = 0;
        int sinonimosEmK = 0;
        double mrr = 0;
        long contexto = 0;
        var comResposta = new ArrayList<Double>();
        var semResposta = new ArrayList<Double>();
        var acertos = new ArrayList<Double>();
        var erros = new ArrayList<String>();
        for (Pergunta p : perguntas) {
            List<Trecho> ordem = trechos.stream()
                    .sorted(Comparator.comparingDouble((Trecho t) -> -cosseno(p.vetor(), t.vetor())))
                    .toList();
            double melhor = cosseno(p.vetor(), ordem.getFirst().vetor());
            if (!p.temResposta()) {
                semResposta.add(melhor);
                continue;
            }
            comResposta.add(melhor);
            contexto += ordem.stream().limit(TOP_K).mapToInt(t -> t.texto().length()).sum();
            int posicao = 0;
            while (posicao < ordem.size() && !acerta(p, ordem.get(posicao))) {
                posicao++;
            }
            if (posicao < ordem.size()) {
                mrr += 1.0 / (posicao + 1);
            }
            acertosEm1 += posicao == 0 ? 1 : 0;
            acertosEmK += posicao < TOP_K ? 1 : 0;
            if (p.sinonimo()) {
                sinonimos++;
                sinonimosEm1 += posicao == 0 ? 1 : 0;
                sinonimosEmK += posicao < TOP_K ? 1 : 0;
            }
            if (posicao < TOP_K) {
                acertos.add(cosseno(p.vetor(), ordem.get(posicao).vetor()));
            } else {
                erros.add(p.texto() + (posicao < ordem.size() ? " (posição " + (posicao + 1) + ")" : " (frase partida)"));
            }
        }
        comResposta.sort(null);
        semResposta.sort(null);
        // Chance de uma pergunta com resposta ter score maior que uma sem: 1 separa tudo, 0,5 é sorte.
        double separacao = comResposta.stream()
                .mapToDouble(c -> semResposta.stream().mapToDouble(s -> c > s ? 1 : 0).average().orElseThrow())
                .average().orElseThrow();
        int n = comResposta.size();
        String linha = String.format(Locale.ROOT, "| %s | %d | %.2f | %.2f | %.2f | %d / %d de %d | %.2f / %.2f / %.2f | %.2f / %.2f | %.3f | %d | %.1f |",
                nome, trechos.size(), (double) acertosEm1 / n, (double) acertosEmK / n, mrr / n,
                sinonimosEm1, sinonimosEmK, sinonimos,
                comResposta.getFirst(), comResposta.get(n / 10), comResposta.get(n / 2),
                semResposta.get(semResposta.size() / 2), semResposta.getLast(), separacao, contexto / n, nanos / 1e9);
        erros.forEach(e -> System.err.println("fora do top-" + TOP_K + " [" + nome + "] " + e));
        return new Medida(linha, acertos, semResposta);
    }

    static boolean acerta(Pergunta p, Trecho t) {
        return t.documento().equals(p.documento()) && semEspacosRepetidos(t.texto()).contains(p.frase());
    }

    /** Texto extraído e mascarado de cada documento, como na ingestão. */
    static Map<String, String> documentos() throws IOException {
        var extrator = new ExtratorTika();
        var textos = new LinkedHashMap<String, String>();
        try (Stream<Path> arquivos = Files.list(EVAL.resolve("docs"))) {
            for (Path arquivo : arquivos.sorted().toList()) {
                String nome = arquivo.getFileName().toString();
                textos.put(nome, MascaradorDePii.mascarar(extrator.extrair(Files.newInputStream(arquivo), nome)));
            }
        }
        return textos;
    }

    static List<Pergunta> perguntas(EmbeddingModel embeddings) throws IOException {
        var json = JsonMapper.builder().build();
        var perguntas = new ArrayList<Pergunta>();
        for (String linha : Files.readAllLines(EVAL.resolve("dataset.jsonl"))) {
            JsonNode no = json.readTree(linha);
            String texto = no.get("question").asString();
            JsonNode esperados = no.get("expected_documents");
            perguntas.add(new Pergunta(
                    texto,
                    esperados.isEmpty() ? null : esperados.get(0).asString(),
                    esperados.isEmpty() ? null : no.get("expected_text").asString(),
                    no.path("synonym").asBoolean(false),
                    embeddings.embed(texto)));
        }
        return perguntas;
    }

    /** Pode ser vazia, mas não faltar: a medição sairia pior sem dizer por quê. */
    private static String obrigatoria(String variavel) {
        return Objects.requireNonNull(System.getenv(variavel), "defina " + variavel);
    }

    static double cosseno(float[] a, float[] b) {
        double produto = 0;
        double normaA = 0;
        double normaB = 0;
        for (int i = 0; i < a.length; i++) {
            produto += a[i] * b[i];
            normaA += a[i] * a[i];
            normaB += b[i] * b[i];
        }
        return produto / Math.sqrt(normaA * normaB);
    }

    static String semEspacosRepetidos(String texto) {
        return texto.replaceAll("\\s+", " ");
    }
}
