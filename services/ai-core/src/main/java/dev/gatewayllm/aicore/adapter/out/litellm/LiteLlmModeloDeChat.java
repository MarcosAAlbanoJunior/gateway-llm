package dev.gatewayllm.aicore.adapter.out.litellm;

import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.application.RespostaDoModelo;
import dev.gatewayllm.aicore.application.Uso;
import dev.gatewayllm.aicore.domain.Perfil;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * Chama o modelo de chat pelo LiteLLM, pela API compatível com OpenAI (ADR-0003). Um cliente por
 * chave virtual, escolhido pelo perfil do solicitante (ADR-0014).
 *
 * <p>O {@code traceparent} vai como cabeçalho de cada pedido (§6.1): no streaming, o SDK da OpenAI troca
 * de thread antes de o cliente HTTP do Spring AI capturar o contexto, e o span dele abriria outro trace.
 * Por isso a observação do cliente HTTP fica desligada, e só a do modelo, ligada.
 */
public final class LiteLlmModeloDeChat implements ModeloDeChat {

    private final Map<Perfil, ChatModel> clientesPorPerfil;
    private final ObservationRegistry observacoes;
    private final Supplier<Map<String, String>> cabecalhosDoTrace;

    private LiteLlmModeloDeChat(
            Map<Perfil, ChatModel> clientesPorPerfil,
            ObservationRegistry observacoes,
            Supplier<Map<String, String>> cabecalhosDoTrace) {
        this.clientesPorPerfil = Map.copyOf(clientesPorPerfil);
        this.observacoes = observacoes;
        this.cabecalhosDoTrace = cabecalhosDoTrace;
    }

    /** @param cabecalhosDoTrace cabeçalhos que continuam o trace da thread que os pede; vazio sem trace */
    public static LiteLlmModeloDeChat criar(
            LiteLlmPropriedades props, ObservationRegistry observacoes, Supplier<Map<String, String>> cabecalhosDoTrace) {
        var clientes = new EnumMap<Perfil, ChatModel>(Perfil.class);
        clientes.put(Perfil.ANALISTA, cliente(props, props.chaveAnalista(), observacoes));
        clientes.put(Perfil.GESTOR, cliente(props, props.chaveGestor(), observacoes));
        return new LiteLlmModeloDeChat(clientes, observacoes, cabecalhosDoTrace);
    }

    private static ChatModel cliente(LiteLlmPropriedades props, String chave, ObservationRegistry observacoes) {
        return cliente(OpenAiChatOptions.builder()
                .baseUrl(props.urlDaApi())
                .apiKey(chave)
                .model(props.modelo())
                .temperature(props.temperaturaDaResposta())
                .streamUsage(true)
                .build(), observacoes);
    }

    /** Cliente com a observação do modelo ligada e a do HTTP desligada. */
    static ChatModel cliente(OpenAiChatOptions opcoes, ObservationRegistry observacoes) {
        return OpenAiChatModel.builder()
                .options(opcoes)
                .observationRegistry(observacoes)
                .httpClientBuilderCustomizer(http -> http.observationRegistry(ObservationRegistry.NOOP))
                .build();
    }

    @Override
    public RespostaDoModelo responder(Perfil perfil, String instrucoes, String pergunta, Consumer<String> aoReceberTrecho) {
        ChatModel cliente = clientesPorPerfil.get(perfil);
        var opcoes = ((OpenAiChatOptions) cliente.getOptions()).mutate().customHeaders(cabecalhosDoTrace.get()).build();
        var prompt = new Prompt(List.of(new SystemMessage(instrucoes), new UserMessage(pergunta)), opcoes);
        var modelo = new AtomicReference<String>();
        var uso = new AtomicReference<>(new Uso(0, 0));
        var respostas = cliente.stream(prompt)
                // Antes do doOnNext: uma falha ao entregar o trecho ao navegador não é do modelo.
                .onErrorMap(e -> LiteLlmFalhouException.de("chat", e))
                .doOnNext(resposta -> {
                    texto(resposta, aoReceberTrecho);
                    metadados(resposta, modelo, uso);
                })
                // O stream do Spring AI lê a observação pai do contexto do Reactor, não da thread.
                .contextWrite(contexto -> {
                    Observation atual = observacoes.getCurrentObservation();
                    return atual == null ? contexto : contexto.put(ObservationThreadLocalAccessor.KEY, atual);
                });
        try {
            respostas.blockLast();
        } catch (LiteLlmFalhouException e) {
            throw e.registrada();
        }
        return new RespostaDoModelo(modelo.get(), uso.get());
    }

    private static void metadados(ChatResponse resposta, AtomicReference<String> modelo, AtomicReference<Uso> uso) {
        var metadados = resposta.getMetadata();
        if (metadados == null) {
            return;
        }
        if (metadados.getModel() != null && !metadados.getModel().isBlank()) {
            modelo.set(metadados.getModel());
        }
        var u = metadados.getUsage();
        if (u != null && u.getTotalTokens() != null && u.getTotalTokens() > 0) {
            uso.set(new Uso(valor(u.getPromptTokens()), valor(u.getCompletionTokens())));
        }
    }

    private static long valor(Integer n) {
        return n == null ? 0 : n;
    }

    private static void texto(ChatResponse resposta, Consumer<String> aoReceberTrecho) {
        if (resposta.getResult() == null) {
            return;
        }
        String texto = resposta.getResult().getOutput().getText();
        if (texto != null && !texto.isEmpty()) {
            aoReceberTrecho.accept(texto);
        }
    }
}
