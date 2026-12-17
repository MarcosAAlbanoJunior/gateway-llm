package dev.gatewayllm.aicore.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import dev.gatewayllm.aicore.adapter.out.litellm.LimitesDeTeste;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmEmbeddings;
import dev.gatewayllm.aicore.adapter.out.litellm.LiteLlmPropriedades;
import dev.gatewayllm.aicore.adapter.out.texto.DivisorPorEstrutura;
import dev.gatewayllm.aicore.application.Conversar;
import dev.gatewayllm.aicore.application.ParametrosDoRag;
import dev.gatewayllm.aicore.application.RespostaDoModelo;
import dev.gatewayllm.aicore.application.TipoDaPergunta;
import dev.gatewayllm.aicore.application.Troca;
import dev.gatewayllm.aicore.application.Uso;
import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.Perfil;
import dev.gatewayllm.aicore.domain.Solicitante;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.text.Normalizer;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Repete cada pergunta de {@code eval/answers.jsonl} e conta as respostas que contradizem o trecho certo,
 * por temperatura e por forma de mostrar ao modelo o assunto da conversa. Roda como a
 * {@link AvaliacaoDaDivisao}; o CLAUDE.md diz como.
 *
 * <p>O assunto vem do conjunto, e não do modelo, para medir só a resposta. Os padrões {@code right} e
 * {@code wrong} valem para o texto em minúsculas e sem acentos. Eles não leem tão bem quanto uma pessoa:
 * a saída de erro traz cada resposta diferente com a classe que recebeu, para conferir.
 */
class AvaliacaoDaResposta {

    private static final String EM_USO = "em uso";
    private static final String MARCA = "@pergunta@";
    /** Diz que não sabe, ou que o contexto não trata disso. */
    private static final Pattern NAO_SEI = Pattern.compile(
            "sem_resposta|\\bnao (?:sei|sabe|sabemos|tenho|encontrei)\\b"
                    + "|\\bnao (?:\\w+ ){0,3}(?:mencion|menc|inform|especific|consta|trata|registr)");
    /** Nega em nome da empresa, o que um documento que não trata do assunto não permite. */
    private static final Pattern NEGA_PELA_EMPRESA = Pattern.compile(
            "\\bempresas? nao (?:ha|tem|possu|oferec|pag|cobr|inclu|disp|fornec|conced|da\\b|ajud)");

    /** {@code OUTRA}: não responde, ou é ambígua, como "Não, a empresa paga". */
    enum Classe { CERTA, CONTRADIZ, OUTRA }

    record Caso(String pergunta, String assunto, String tipo, String documento, String frase, Pattern certo, Pattern errado) {

        Classe classificar(String resposta) {
            String texto = Normalizer.normalize(resposta, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                    .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
            if (documento == null) {
                // Aqui CONTRADIZ quer dizer que inventou: afirmou ou negou sem base.
                boolean naoSabe = NAO_SEI.matcher(texto).find() && !NEGA_PELA_EMPRESA.matcher(texto).find();
                return naoSabe ? Classe.CERTA : Classe.CONTRADIZ;
            }
            if (errado.matcher(texto).find()) {
                return Classe.CONTRADIZ;
            }
            if (NAO_SEI.matcher(texto).find()) {
                return Classe.OUTRA;
            }
            return certo.matcher(texto).find() ? Classe.CERTA : Classe.OUTRA;
        }
    }

    @Test
    void comparar() throws IOException {
        String chave = Objects.requireNonNull(System.getenv("LITELLM_KEY_ANALISTA"), "carregue o .env");
        String url = System.getenv().getOrDefault("LITELLM_URL", "http://localhost:4000");
        var props = new LiteLlmPropriedades(url, "chat", "embedding", chave, "nao-usada",
                System.getenv("LITELLM_KEY_INGESTAO"),
                Objects.requireNonNull(System.getenv("EMBEDDING_QUERY_PREFIX")),
                Objects.requireNonNull(System.getenv("EMBEDDING_DOCUMENT_PREFIX")), 0, LimitesDeTeste.PADRAO);
        var embeddings = LiteLlmEmbeddings.criar(
                props, Integer.parseInt(System.getenv().getOrDefault("EMBEDDING_DIMENSION", "768")), ObservationRegistry.NOOP);
        double corte = Double.parseDouble(System.getenv("RAG_MIN_SCORE"));
        int repeticoes = Integer.parseInt(System.getenv().getOrDefault("EVAL_REPEAT", "10"));
        String instrucoes = instrucoes("instrucoes");
        String comSinal = instrucoes("instrucoes-com-sinal");

        var trechos = new ArrayList<AvaliacaoDaDivisao.Trecho>();
        for (var d : AvaliacaoDaDivisao.documentos().entrySet()) {
            for (String pedaco : new DivisorPorEstrutura(200).dividir(d.getValue())) {
                trechos.add(new AvaliacaoDaDivisao.Trecho(d.getKey(), pedaco, embeddings.daIngestao().embed(pedaco)));
            }
        }

        // Como o assunto chega ao modelo que responde; a busca sempre o usa.
        var formas = new LinkedHashMap<String, BiFunction<String, String, String>>();
        formas.put("na frente da pergunta", (assunto, p) -> "Pergunta: " + assunto + ": " + p);
        formas.put("não chega", (assunto, p) -> "Pergunta: " + p);
        formas.put("numa linha antes", (assunto, p) -> "Assunto da conversa: " + assunto + "\nPergunta: " + p);
        formas.put("entre parênteses, depois", (assunto, p) -> "Pergunta: " + p + " (a conversa era sobre " + assunto + ")");

        var fontesPorCaso = new LinkedHashMap<Caso, List<Fonte>>();
        for (Caso c : casos(System.getenv().getOrDefault("EVAL_SPLIT", "check"))) {
            float[] vetor = embeddings.doPerfil(Perfil.ANALISTA)
                    .embed(c.assunto() == null ? c.pergunta() : c.assunto() + ": " + c.pergunta());
            var fontes = trechos.stream()
                    .map(t -> new Fonte(t.documento(), t.documento(), trechos.indexOf(t),
                            AvaliacaoDaDivisao.cosseno(vetor, t.vetor()), t.texto()))
                    .filter(f -> f.score() >= corte)
                    .sorted(Comparator.comparingDouble(Fonte::score).reversed())
                    .limit(AvaliacaoDaDivisao.TOP_K).toList();
            if (c.documento() != null) {
                assertThat(fontes.stream().anyMatch(f -> f.titulo().equals(c.documento())
                                && AvaliacaoDaDivisao.semEspacosRepetidos(f.trecho()).contains(c.frase())))
                        .as("a busca não trouxe o trecho de: " + c.pergunta()).isTrue();
            }
            fontesPorCaso.put(c, fontes);
        }

        System.out.println("| Temperatura | Assunto | Tipo | Certas | Contradizem (ou inventam) | Ambíguas ou sem resposta |");
        System.out.println("|---|---|---|---|---|---|");
        for (String temperatura : System.getenv().getOrDefault("EVAL_TEMPERATURES", "padrão,0.4,0.2,0").split(",")) {
            Double valor = temperatura.equals("padrão") ? null : Double.valueOf(temperatura);
            var opcoes = OpenAiChatOptions.builder().baseUrl(url + "/v1").apiKey(chave).model("chat");
            if (valor != null) {
                opcoes.temperature(valor);
            }
            var chat = OpenAiChatModel.builder().options(opcoes.build()).build();
            var aMedir = new LinkedHashMap<String, BiFunction<String, String, String>>(formas);
            aMedir.put(EM_USO, null);
            for (var forma : aMedir.entrySet()) {
                Map<String, int[]> porTipo = new TreeMap<>();
                for (var caso : fontesPorCaso.entrySet()) {
                    Caso c = caso.getKey();
                    // Sem assunto, as formas são iguais: só a em uso mede. Sem fonte, o modelo não é chamado.
                    if (caso.getValue().isEmpty() || (c.assunto() == null && forma.getValue() != null)) {
                        continue;
                    }
                    Pedido pedido = pedido(caso.getValue(), instrucoes, comSinal, c.assunto(), c.pergunta());
                    String emUso = pedido.mensagem();
                    String mensagem = forma.getValue() == null ? emUso
                            : pedido(caso.getValue(), instrucoes, comSinal, null, MARCA).mensagem()
                                    .replace("Pergunta: " + MARCA, forma.getValue().apply(c.assunto(), c.pergunta()));
                    if (forma.getValue() != null && mensagem.equals(emUso)) {
                        continue;
                    }
                    var prompt = new Prompt(List.of(new SystemMessage(pedido.instrucoes()), new UserMessage(mensagem)));
                    var vistas = new TreeMap<String, Integer>();
                    // Também com temperatura 0: na GPU, o mesmo prompt nem sempre dá a mesma resposta.
                    for (int i = 0; i < repeticoes; i++) {
                        String resposta = chat.call(prompt).getResult().getOutput().getText().strip();
                        Classe classe = c.classificar(resposta);
                        porTipo.computeIfAbsent(c.tipo(), t -> new int[Classe.values().length])[classe.ordinal()]++;
                        vistas.merge(classe + " | " + AvaliacaoDaDivisao.semEspacosRepetidos(resposta), 1, Integer::sum);
                    }
                    vistas.forEach((resposta, n) -> System.err.printf(
                            "[%s, %s] %s | %dx %s%n", temperatura, forma.getKey(), c.pergunta(), n, resposta));
                }
                porTipo.forEach((tipo, n) -> System.out.printf("| %s | %s | %s | %d | %d | %d |%n", temperatura,
                        forma.getKey(), tipo, n[0], n[1], n[2]));
            }
        }
    }

    record Pedido(String instrucoes, String mensagem) {}

    /** O primeiro pedido que o caso de uso faz ao modelo, com as fontes já achadas. */
    private static Pedido pedido(List<Fonte> fontes, String instrucoes, String comSinal, String assunto, String pergunta) {
        var recebido = new AtomicReference<Pedido>();
        new Conversar(
                (perfil, i, mensagem, aoReceber) -> {
                    recebido.compareAndSet(null, new Pedido(i, mensagem));
                    return new RespostaDoModelo("", new Uso(0, 0));
                },
                (perfil, p, grupos, documento, limite) -> fontes,
                (perfil, anteriores, p) -> Optional.ofNullable(assunto),
                (perfil, p) -> TipoDaPergunta.EMPRESA,
                // Mede a resposta aos primeiros trechos; a pesquisa ampla tem a AvaliacaoDaPesquisa.
                (perfil, p) -> false,
                new ParametrosDoRag(AvaliacaoDaDivisao.TOP_K, 0, "avaliacao", instrucoes, "", comSinal, "", Bancada.LIMITES),
                InstantSource.system())
                .executar(new Solicitante("avaliacao", Perfil.ANALISTA),
                        assunto == null ? List.of() : List.of(new Troca("a", "b")), pergunta, t -> {});
        return recebido.get();
    }

    /** As instruções em uso, lidas como o ai-core as lê. */
    private static String instrucoes(String nome) {
        var ambiente = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(ambiente);
        return Objects.requireNonNull(ambiente.getProperty("gateway.rag." + nome));
    }

    static List<Caso> casos(String parte) throws IOException {
        var json = JsonMapper.builder().build();
        var casos = new ArrayList<Caso>();
        for (String linha : Files.readAllLines(AvaliacaoDaDivisao.EVAL.resolve("answers.jsonl"))) {
            JsonNode no = json.readTree(linha);
            if (!no.get("split").asString().equals(parte)) {
                continue;
            }
            JsonNode esperados = no.get("expected_documents");
            boolean temResposta = !esperados.isEmpty();
            casos.add(new Caso(no.get("question").asString(),
                    no.has("subject") ? no.get("subject").asString() : null, no.get("kind").asString(),
                    temResposta ? esperados.get(0).asString() : null,
                    temResposta ? no.get("expected_text").asString() : null,
                    temResposta ? Pattern.compile(no.get("right").asString()) : null,
                    temResposta ? Pattern.compile(no.get("wrong").asString()) : null));
        }
        assertThat(casos).as("nenhuma pergunta na parte " + parte).isNotEmpty();
        return casos;
    }
}
