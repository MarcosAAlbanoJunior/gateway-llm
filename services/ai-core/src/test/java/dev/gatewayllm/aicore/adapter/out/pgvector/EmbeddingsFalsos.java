package dev.gatewayllm.aicore.adapter.out.pgvector;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * Modelo de embedding dublê: devolve o vetor fixado para o texto ou, sem vetor fixado, um vetor
 * derivado do hash do texto. Registra os textos recebidos.
 */
final class EmbeddingsFalsos implements EmbeddingModel {

    final List<String> textosRecebidos = new CopyOnWriteArrayList<>();
    private final Map<String, float[]> fixados = new HashMap<>();
    private final int dimensao;

    EmbeddingsFalsos(int dimensao) {
        this.dimensao = dimensao;
    }

    EmbeddingsFalsos fixar(String texto, float... vetor) {
        fixados.put(texto, vetor);
        return this;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<String> textos = request.getInstructions();
        textosRecebidos.addAll(textos);
        return new EmbeddingResponse(IntStream.range(0, textos.size())
                .mapToObj(i -> new Embedding(vetor(textos.get(i)), i))
                .toList());
    }

    @Override
    public float[] embed(Document document) {
        return call(new EmbeddingRequest(List.of(document.getText()), null)).getResult().getOutput();
    }

    @Override
    public int dimensions() {
        return dimensao;
    }

    private float[] vetor(String texto) {
        float[] fixado = fixados.get(texto);
        if (fixado != null) {
            return fixado;
        }
        float[] v = new float[dimensao];
        int h = texto.hashCode();
        for (int i = 0; i < dimensao; i++) {
            v[i] = 1 + ((h >>> (i * 4)) & 0xF);
        }
        return v;
    }
}
