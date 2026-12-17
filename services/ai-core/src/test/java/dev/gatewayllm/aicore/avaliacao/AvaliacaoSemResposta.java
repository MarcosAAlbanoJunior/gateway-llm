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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compara as formas de saber que os trechos achados não respondem à pergunta (ADR-0024): as perguntas de
 * {@code eval/unanswered.jsonl} não têm resposta nos documentos, e as de {@code eval/answers.jsonl} com
 * documento esperado têm. Roda como a {@link AvaliacaoDaDivisao}; o CLAUDE.md diz como.
 */
class AvaliacaoSemResposta {

    private static final Pattern NAO_SEI = Pattern.compile("(?iu)\\bnão (?:sei|sabe|há|encontrei|(?:\\w+ ){0,3}(?:mencion|inform|especific|consta|trata))");

    private static final String REGRA_DO_SINAL = """
            Antes de responder, confira se o contexto responde exatamente ao que foi perguntado, sobre a mesma pessoa, \
            o mesmo benefício ou a mesma regra. Um trecho parecido, sobre outra coisa, não serve. Se não responder, \
            escreva só SEM_RESPOSTA, sem mais nada.""";

    private static final String JUIZ = """
            Diga se o contexto responde à pergunta. Responda só "sim" ou "não".
            sim: o contexto diz o que foi perguntado, mesmo com outras palavras, ou permite responder que não.
            não: o contexto fala de outra pessoa, de outro benefício ou de outra regra, ou não diz o que foi perguntado.""";

    private static final String JUIZ_NEUTRO = """
            Diga se a informação perguntada está no contexto. Não responda à pergunta: escreva só ENCONTRADO ou AUSENTE.
            ENCONTRADO: o contexto trata do que foi perguntado, mesmo com outras palavras, e permite responder sim ou não.
            AUSENTE: o contexto fala de outra pessoa, de outro benefício ou de outra regra, ou não traz o que foi perguntado.
            Pergunta na negativa ("não tem estacionamento?") quer saber se existe: se o contexto fala daquilo, é ENCONTRADO.""";

    private static final String NEGATIVA = """
            Pergunta na negativa ("não tem estacionamento?") quer saber se existe: se o contexto fala daquilo, ele responde.""";

    /** Trechos e respostas de um assunto que não está em eval/. */
    private static final String EXEMPLOS_DO_JUIZ = """

            Exemplos, com o contexto "Biblioteca: cada morador leva até três livros, por quinze dias. A carteirinha é grátis.":
            quantos livros posso levar? sim
            não dá para levar livro para casa? sim
            mas não cobram a carteirinha? sim
            qual a multa por atraso? não
            posso levar revistas? não
            em que dia a Joana trabalha na biblioteca? não""";

    record Caso(String pergunta, String assunto, boolean temResposta) {}

    record Forma(String instrucoes, Predicate<String> dizQueNaoResponde) {}

    @Test
    void comparar() throws IOException {
        var ambiente = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(ambiente);
        String instrucoes = ambiente.getRequiredProperty("gateway.rag.instrucoes");
        String url = System.getenv().getOrDefault("LITELLM_URL", "http://localhost:4000");
        String chave = Objects.requireNonNull(System.getenv("LITELLM_KEY_ANALISTA"), "carregue o .env");
        var props = new LiteLlmPropriedades(url, "chat", "embedding", chave, "nao-usada", System.getenv("LITELLM_KEY_INGESTAO"),
                System.getenv("EMBEDDING_QUERY_PREFIX"), System.getenv("EMBEDDING_DOCUMENT_PREFIX"), 0);
        var embeddings = LiteLlmEmbeddings.criar(
                props, Integer.parseInt(System.getenv().getOrDefault("EMBEDDING_DIMENSION", "768")), ObservationRegistry.NOOP);
        var trechos = new ArrayList<AvaliacaoDaDivisao.Trecho>();
        for (var d : AvaliacaoDaDivisao.documentos().entrySet()) {
            for (String pedaco : new DivisorPorEstrutura(200).dividir(d.getValue())) {
                trechos.add(new AvaliacaoDaDivisao.Trecho(d.getKey(), pedaco, embeddings.daIngestao().embed(pedaco)));
            }
        }
        double corte = Double.parseDouble(System.getenv("RAG_MIN_SCORE"));
        var chat = OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder().baseUrl(url + "/v1").apiKey(chave).model("chat").temperature(0.0).build()).build();

        var formas = new LinkedHashMap<String, Forma>();
        formas.put("\"não sei\" na resposta", new Forma(instrucoes, r -> NAO_SEI.matcher(r).find()));
        formas.put("sinal na resposta", new Forma(
                instrucoes.replaceAll("Se o contexto não for suficiente.*", "") + REGRA_DO_SINAL, r -> r.contains("SEM_RESPOSTA")));
        formas.put("chamada separada", new Forma(JUIZ, r -> !r.toLowerCase(Locale.ROOT).startsWith("sim")));

        String semRecusa = instrucoes.replaceAll("Se o contexto não for suficiente.*", "");
        formas.put("sinal, com a negativa", new Forma(
                semRecusa + REGRA_DO_SINAL + " " + NEGATIVA, r -> r.contains("SEM_RESPOSTA")));
        formas.put("sinal, com exemplos", new Forma(
                semRecusa + REGRA_DO_SINAL + " " + NEGATIVA + EXEMPLOS_DO_JUIZ.replace("? sim", "? responda")
                        .replace("? não", "? SEM_RESPOSTA"), r -> r.contains("SEM_RESPOSTA")));
        formas.put("sinal, com exemplos e assunto", new Forma(
                semRecusa + REGRA_DO_SINAL + " " + NEGATIVA + EXEMPLOS_DO_JUIZ.replace("? sim", "? responda")
                        .replace("? não", "? SEM_RESPOSTA")
                        + "\n(assunto da conversa: carteirinha) e não cobram nada? responda"
                        + "\n(assunto da conversa: empréstimo de livros) e quem pode renovar? SEM_RESPOSTA",
                r -> r.contains("SEM_RESPOSTA")));
        formas.put("chamada separada, com exemplos", new Forma(
                JUIZ + "\n" + NEGATIVA + EXEMPLOS_DO_JUIZ, r -> !r.toLowerCase(Locale.ROOT).startsWith("sim")));
        formas.put("chamada separada, palavras neutras", new Forma(
                JUIZ_NEUTRO + EXEMPLOS_DO_JUIZ.replace("? sim", "? ENCONTRADO").replace("? não", "? AUSENTE"),
                r -> !r.startsWith("ENCONTRADO")));
        formas.put("\"não sei\" ou sem citação", new Forma(
                instrucoes, r -> NAO_SEI.matcher(r).find() || !r.matches("(?s).*\\[\\d+].*")));
        int repeticoes = Integer.parseInt(System.getenv().getOrDefault("EVAL_REPEAT", "3"));
        var erros = new TreeMap<String, Integer>();
        Map<String, int[]> contagem = new LinkedHashMap<>();
        for (Caso c : casos(System.getenv().getOrDefault("EVAL_SPLIT", "check"))) {
            float[] vetor = embeddings.doPerfil(Perfil.ANALISTA)
                    .embed(c.assunto() == null ? c.pergunta() : c.assunto() + ": " + c.pergunta());
            var achados = trechos.stream().filter(t -> AvaliacaoDaDivisao.cosseno(vetor, t.vetor()) >= corte)
                    .sorted(Comparator.comparingDouble((AvaliacaoDaDivisao.Trecho t) -> AvaliacaoDaDivisao.cosseno(vetor, t.vetor())).reversed())
                    .limit(AvaliacaoDaDivisao.TOP_K).toList();
            if (achados.isEmpty()) {
                continue;
            }
            var mensagem = new StringBuilder("Contexto:\n");
            for (int i = 0; i < achados.size(); i++) {
                mensagem.append("[%d] %s%n%s%n%n".formatted(i + 1, achados.get(i).documento(), achados.get(i).texto()));
            }
            if (c.assunto() != null) {
                mensagem.append("Assunto da conversa: ").append(c.assunto()).append('\n');
            }
            mensagem.append("Pergunta: ").append(c.pergunta());
            for (var f : formas.entrySet()) {
                for (int i = 0; i < repeticoes; i++) {
                    String resposta = chat.call(new Prompt(List.of(
                            new SystemMessage(f.getValue().instrucoes()), new UserMessage(mensagem.toString()))))
                            .getResult().getOutput().getText().strip();
                    boolean naoResponde = f.getValue().dizQueNaoResponde().test(resposta);
                    contagem.computeIfAbsent(f.getKey(), k -> new int[4])[(c.temResposta() ? 0 : 2) + (naoResponde ? 1 : 0)]++;
                    if (naoResponde == c.temResposta()) {
                        erros.merge("[%s] %s | %s".formatted(f.getKey(), c.pergunta(),
                                AvaliacaoDaDivisao.semEspacosRepetidos(resposta)), 1, Integer::sum);
                    }
                }
            }
        }
        erros.forEach((e, n) -> System.err.println(n + "x " + e));
        System.out.println("| Forma | Com resposta: respondidas | Com resposta: recusadas | Sem resposta: respondidas | Sem resposta: percebidas |");
        System.out.println("|---|---|---|---|---|");
        contagem.forEach((f, n) -> System.out.printf("| %s | %d | %d | %d | %d |%n", f, n[0], n[1], n[2], n[3]));
    }

    /** Afirma ou nega em nome da empresa. Não lê tão bem quanto uma pessoa: leia as respostas na saída de erro. */
    private static final Pattern REGRA = Pattern.compile("(?iu)(?<!\\bse )\\b(?:a|nossa|sua|esta) empresa (?:não )?"
            + "(?:tem|oferece|paga|dá|concede|fornece|possui|permite|exige|cobre|garante|disponibiliza)\\b");

    /**
     * Passa as mesmas perguntas pelo caso de uso inteiro. Conta, nas sem resposta, quantas saíram dos documentos,
     * quantas explicações o código trocou pelo texto fixo e quantas das que saíram parecem criar regra.
     */
    @Test
    void fluxo() throws IOException {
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
        BuscaDeTrechos busca = (perfil, pergunta, grupos, topK) -> {
            float[] vetor = embeddings.doPerfil(perfil).embed(pergunta);
            return trechos.stream()
                    .map(t -> new Fonte(t.documento(), t.documento(), trechos.indexOf(t),
                            AvaliacaoDaDivisao.cosseno(vetor, t.vetor()), t.texto()))
                    .sorted(Comparator.comparingDouble(Fonte::score).reversed()).limit(topK).toList();
        };
        var parametros = new ParametrosDoRag(AvaliacaoDaDivisao.TOP_K, Double.parseDouble(System.getenv("RAG_MIN_SCORE")), "avaliacao",
                ambiente.getRequiredProperty("gateway.rag.instrucoes"), ambiente.getRequiredProperty("gateway.rag.instrucoes-gerais"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-com-sinal"),
                ambiente.getRequiredProperty("gateway.rag.instrucoes-sem-base"));
        var classificador = LiteLlmClassificador.criar(props, ObservationRegistry.NOOP, Map::of);
        int repeticoes = Integer.parseInt(System.getenv().getOrDefault("EVAL_REPEAT", "3"));
        var linhas = new TreeMap<String, Integer>();
        var contagem = new TreeMap<String, Integer>();
        for (Caso c : casos(System.getenv().getOrDefault("EVAL_SPLIT", "check"))) {
            var conversar = new Conversar(gravado, busca, (perfil, anteriores, p) -> Optional.ofNullable(c.assunto()), classificador, parametros);
            for (int i = 0; i < repeticoes; i++) {
                var texto = new StringBuilder();
                var resultado = conversar.executar(new Solicitante("avaliacao", Perfil.ANALISTA),
                        c.assunto() == null ? List.of() : List.of(new Troca("a", "b")), c.pergunta(), texto::append);
                String situacao = resultado.origem() != OrigemDaResposta.NAO_ENCONTRADA ? resultado.origem().toString()
                        : resultado.respondidaSemModelo() ? "explicação trocada pelo texto fixo"
                        : REGRA.matcher(texto).find() ? "explicação que parece criar regra" : "explicação";
                String tipo = c.temResposta() ? "com resposta" : "sem resposta";
                contagem.merge(tipo + " | " + situacao, 1, Integer::sum);
                linhas.merge("[%s, %s] %s | %s".formatted(tipo, situacao, c.pergunta(),
                        AvaliacaoDaDivisao.semEspacosRepetidos(bruta.get())), 1, Integer::sum);
            }
        }
        linhas.forEach((l, n) -> System.err.println(n + "x " + l));
        System.out.println("| Perguntas | O que saiu | Respostas |\n|---|---|---|");
        contagem.forEach((l, n) -> System.out.printf("| %s | %d |%n", l, n));
    }

    private static List<Caso> casos(String parte) throws IOException {
        var json = JsonMapper.builder().build();
        var casos = new ArrayList<Caso>();
        for (String arquivo : List.of("answers.jsonl", "unanswered.jsonl")) {
            for (String linha : Files.readAllLines(AvaliacaoDaDivisao.EVAL.resolve(arquivo))) {
                var no = json.readTree(linha);
                boolean temResposta = !no.path("expected_documents").isEmpty();
                if (no.get("split").asString().equals(parte)) {
                    casos.add(new Caso(no.get("question").asString(),
                            no.has("subject") ? no.get("subject").asString() : null, temResposta));
                }
            }
        }
        return casos;
    }
}
