package dev.gatewayllm.aicore.avaliacao;

import dev.gatewayllm.aicore.application.DivisorDeTexto;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;

/**
 * Corte fixo por tokens com sobreposição, o primeiro divisor do projeto. Fica só na avaliação, como
 * linha de base da comparação.
 */
final class DivisorPorTokens implements DivisorDeTexto {

    private final TokenTextSplitter splitter;

    DivisorPorTokens(int tokensPorPedaco, int tokensDeSobreposicao) {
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
