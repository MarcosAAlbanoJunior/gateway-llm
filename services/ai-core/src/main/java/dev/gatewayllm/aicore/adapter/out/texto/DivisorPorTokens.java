package dev.gatewayllm.aicore.adapter.out.texto;

import dev.gatewayllm.aicore.application.DivisorDeTexto;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;

/**
 * Divide por tokens com o {@code TokenTextSplitter} do Spring AI, com sobreposição entre pedaços
 * (§5.1, passo 3.4). A contagem usa o tokenizador padrão do splitter; para o modelo de embedding ela
 * é aproximada, o que basta para o tamanho de um pedaço.
 */
public final class DivisorPorTokens implements DivisorDeTexto {

    private final TokenTextSplitter splitter;

    public DivisorPorTokens(int tokensPorPedaco, int tokensDeSobreposicao) {
        this.splitter = TokenTextSplitter.builder()
                .withChunkSize(tokensPorPedaco)
                .withChunkOverlap(tokensDeSobreposicao)
                .withMinChunkSizeChars(1)
                .withMinChunkLengthToEmbed(1)
                .withKeepSeparator(true)
                .build();
    }

    @Override
    public List<String> dividir(String texto) {
        if (texto.isBlank()) {
            return List.of();
        }
        return splitter.apply(List.of(new Document(texto))).stream()
                .map(Document::getText)
                .filter(t -> t != null && !t.isBlank())
                .toList();
    }
}
