package dev.gatewayllm.aicore.adapter.out.litellm;

import dev.gatewayllm.aicore.application.AlcanceDaPergunta;
import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * Pergunta ao modelo de chat se ela pede uma informação só ou várias (ADR-0026), com a chave do perfil (ADR-0014).
 * Mudou as instruções ou os exemplos? Rode a {@code AvaliacaoDaPesquisa}.
 */
public final class LiteLlmAlcance implements AlcanceDaPergunta {

    /** Pode ser a primeira chamada ao modelo de chat: cobre a carga dele na memória, num disco lento e na CPU. */
    private static final Duration TEMPO_MAXIMO = Duration.ofSeconds(60);

    private static final String INSTRUCOES = """
            Diga o que a pergunta pede. Responda só com uma palavra: uma, varias.
            uma: pede uma informação só, como um valor, um prazo, uma data, uma pessoa, uma regra, ou se algo existe ou \
            é permitido.
            varias: pede uma lista, um resumo, uma comparação, a explicação de um tema inteiro, ou junta dois assuntos na \
            mesma pergunta.
            Não responda à pergunta.""";

    private record Exemplo(String pergunta, String resposta) {}

    private static final List<Exemplo> EXEMPLOS = List.of(
            new Exemplo("quanto custa a carteirinha da biblioteca?", "uma"),
            new Exemplo("quais livros a biblioteca tem?", "varias"),
            new Exemplo("posso levar revistas?", "uma"),
            new Exemplo("o que a biblioteca oferece?", "varias"),
            new Exemplo("qual o prazo para devolver um livro?", "uma"),
            new Exemplo("a multa do livro é maior que a da revista?", "varias"),
            new Exemplo("o que acontece se eu perder o livro?", "uma"),
            new Exemplo("quanto tempo fico com o livro e quanto pago de multa?", "varias"),
            new Exemplo("em quais dias ela abre?", "uma"),
            new Exemplo("me fala das regras da biblioteca", "varias"),
            new Exemplo("como funciona a biblioteca?", "varias"),
            new Exemplo("o que eu ganho sendo sócio?", "varias"),
            new Exemplo("quem cuida da biblioteca?", "uma"),
            new Exemplo("fala da sala de leitura", "varias"),
            new Exemplo("a biblioteca empresta o quê?", "varias"),
            new Exemplo("e no sábado?", "uma"),
            new Exemplo("pago a mesma multa no livro e na revista?", "varias"),
            new Exemplo("não tem desconto para estudante?", "uma"));

    private final Map<Perfil, ChatModel> clientesPorPerfil;
    private final Supplier<Map<String, String>> cabecalhosDoTrace;

    private LiteLlmAlcance(Map<Perfil, ChatModel> clientesPorPerfil, Supplier<Map<String, String>> cabecalhosDoTrace) {
        this.clientesPorPerfil = Map.copyOf(clientesPorPerfil);
        this.cabecalhosDoTrace = cabecalhosDoTrace;
    }

    /** @param cabecalhosDoTrace cabeçalhos que continuam o trace da thread que os pede; vazio sem trace */
    public static LiteLlmAlcance criar(
            LiteLlmPropriedades props, ObservationRegistry observacoes, Supplier<Map<String, String>> cabecalhosDoTrace) {
        var clientes = new EnumMap<Perfil, ChatModel>(Perfil.class);
        clientes.put(Perfil.ANALISTA, cliente(props, props.chaveAnalista(), observacoes));
        clientes.put(Perfil.GESTOR, cliente(props, props.chaveGestor(), observacoes));
        return new LiteLlmAlcance(clientes, cabecalhosDoTrace);
    }

    private static ChatModel cliente(LiteLlmPropriedades props, String chave, ObservationRegistry observacoes) {
        return LiteLlmModeloDeChat.cliente(OpenAiChatOptions.builder()
                .baseUrl(props.urlDaApi())
                .apiKey(chave)
                .model(props.modelo())
                .temperature(0.0)
                .maxTokens(4)
                // Falhou? Vale como estreita; tentar de novo só atrasaria a resposta.
                .timeout(TEMPO_MAXIMO)
                .maxRetries(0)
                .build(), observacoes);
    }

    @Override
    public boolean ampla(Perfil perfil, String pergunta) {
        ChatModel cliente = clientesPorPerfil.get(perfil);
        var mensagens = new ArrayList<Message>();
        mensagens.add(new SystemMessage(INSTRUCOES));
        for (Exemplo e : EXEMPLOS) {
            mensagens.add(new UserMessage("Pergunta: " + e.pergunta()));
            mensagens.add(new AssistantMessage(e.resposta()));
        }
        mensagens.add(new UserMessage("Pergunta: " + pergunta));
        var opcoes = ((OpenAiChatOptions) cliente.getOptions()).mutate().customHeaders(cabecalhosDoTrace.get()).build();
        var resultado = LiteLlmFalhouException.traduzindo(
                "alcance da pergunta", () -> cliente.call(new Prompt(mensagens, opcoes))).getResult();
        String texto = resultado == null ? null : resultado.getOutput().getText();
        return texto != null && texto.strip().toLowerCase(Locale.ROOT).startsWith("v");
    }
}
