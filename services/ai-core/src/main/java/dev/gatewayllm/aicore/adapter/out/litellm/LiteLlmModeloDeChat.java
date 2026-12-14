package dev.gatewayllm.aicore.adapter.out.litellm;

import dev.gatewayllm.aicore.application.ModeloDeChat;
import dev.gatewayllm.aicore.application.RespostaDoModelo;
import dev.gatewayllm.aicore.application.Uso;
import dev.gatewayllm.aicore.domain.Perfil;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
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
 */
public final class LiteLlmModeloDeChat implements ModeloDeChat {

    private final Map<Perfil, ChatModel> clientesPorPerfil;

    LiteLlmModeloDeChat(Map<Perfil, ChatModel> clientesPorPerfil) {
        this.clientesPorPerfil = Map.copyOf(clientesPorPerfil);
    }

    public static LiteLlmModeloDeChat criar(LiteLlmPropriedades props) {
        var clientes = new EnumMap<Perfil, ChatModel>(Perfil.class);
        clientes.put(Perfil.ANALISTA, cliente(props, props.chaveAnalista()));
        clientes.put(Perfil.GESTOR, cliente(props, props.chaveGestor()));
        return new LiteLlmModeloDeChat(clientes);
    }

    private static ChatModel cliente(LiteLlmPropriedades props, String chave) {
        var opcoes = OpenAiChatOptions.builder()
                .baseUrl(props.baseUrl().replaceAll("/+$", "") + "/v1")
                .apiKey(chave)
                .model(props.modelo())
                .streamUsage(true)
                .build();
        return OpenAiChatModel.builder().options(opcoes).build();
    }

    @Override
    public RespostaDoModelo responder(Perfil perfil, String instrucoes, String pergunta, Consumer<String> aoReceberTrecho) {
        var prompt = new Prompt(List.of(new SystemMessage(instrucoes), new UserMessage(pergunta)));
        var modelo = new AtomicReference<String>();
        var uso = new AtomicReference<>(new Uso(0, 0));
        clientesPorPerfil.get(perfil).stream(prompt)
                .doOnNext(resposta -> {
                    texto(resposta, aoReceberTrecho);
                    metadados(resposta, modelo, uso);
                })
                .blockLast();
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
