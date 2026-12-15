package dev.gatewayllm.aicore.adapter.out.texto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class DivisorPorTokensTest {

    static String texto(int palavras) {
        return IntStream.range(0, palavras).mapToObj(i -> "palavra" + i).collect(Collectors.joining(" "));
    }

    @Test
    void deveDevolverUmPedacoSoParaTextoCurto() {
        assertThat(new DivisorPorTokens(500, 50).dividir("Um documento curto.")).containsExactly("Um documento curto.");
    }

    @Test
    void deveDividirTextoLongoEmPedacosQueSeSobrepoem() {
        List<String> pedacos = new DivisorPorTokens(100, 20).dividir(texto(400));

        assertThat(pedacos).hasSizeGreaterThan(3);
        for (int i = 1; i < pedacos.size(); i++) {
            String[] anterior = pedacos.get(i - 1).split(" ");
            String ultimaDoAnterior = anterior[anterior.length - 1];
            assertThat(pedacos.get(i)).as("o pedaço %d repete o fim do anterior", i).contains(ultimaDoAnterior);
        }
    }

    @Test
    void naoDevePerderPalavras() {
        List<String> pedacos = new DivisorPorTokens(100, 20).dividir(texto(400));

        var palavras = pedacos.stream().flatMap(p -> List.of(p.split("\\s+")).stream()).collect(Collectors.toSet());
        assertThat(palavras).containsAll(List.of(texto(400).split(" ")));
    }

    @Test
    void naoDeveDevolverPedacoParaTextoEmBranco() {
        assertThat(new DivisorPorTokens(500, 50).dividir("   \n ")).isEmpty();
    }
}
