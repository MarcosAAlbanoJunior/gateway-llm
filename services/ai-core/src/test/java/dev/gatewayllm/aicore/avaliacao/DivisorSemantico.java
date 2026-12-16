package dev.gatewayllm.aicore.avaliacao;

import dev.gatewayllm.aicore.application.DivisorDeTexto;
import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;

/**
 * Divisão semântica por embeddings, só para a comparação: corta entre duas frases quando a distância
 * entre elas passa do percentil dado das distâncias do documento, ou quando o pedaço passaria do teto.
 * Cada frase é comparada junto com as vizinhas, porque frase curta sozinha gera vetor ruidoso.
 */
final class DivisorSemantico implements DivisorDeTexto {

    private final EmbeddingModel embeddings;
    private final int teto;
    private final int percentil;

    DivisorSemantico(EmbeddingModel embeddings, int teto, int percentil) {
        this.embeddings = embeddings;
        this.teto = teto;
        this.percentil = percentil;
    }

    @Override
    public List<String> dividir(String texto) {
        List<String> frases = List.of(texto.replaceAll("(?m)^#+ ", "").split("(?<=[.!?…])\\s+|\\R\\h*\\R\\s*"));
        if (frases.size() < 3) {
            return List.of(String.join(" ", frases));
        }
        var vetores = new ArrayList<float[]>();
        for (int i = 0; i < frases.size(); i++) {
            vetores.add(embeddings.embed(String.join(" ", frases.subList(Math.max(0, i - 1), Math.min(frases.size(), i + 2)))));
        }
        var distancias = new ArrayList<Double>();
        for (int i = 1; i < frases.size(); i++) {
            distancias.add(1 - AvaliacaoDaDivisao.cosseno(vetores.get(i - 1), vetores.get(i)));
        }
        double corte = distancias.stream().sorted().toList().get((distancias.size() - 1) * percentil / 100);

        var contador = new JTokkitTokenCountEstimator();
        var pedacos = new ArrayList<String>();
        String atual = frases.getFirst();
        for (int i = 1; i < frases.size(); i++) {
            String junto = atual + " " + frases.get(i);
            if (distancias.get(i - 1) > corte || contador.estimate(junto) > teto) {
                pedacos.add(atual);
                atual = frases.get(i);
            } else {
                atual = junto;
            }
        }
        pedacos.add(atual);
        return pedacos;
    }
}
