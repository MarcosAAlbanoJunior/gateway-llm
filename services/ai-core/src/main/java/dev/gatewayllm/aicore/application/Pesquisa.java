package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.Fonte;
import dev.gatewayllm.aicore.domain.Perfil;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * As buscas de uma pergunta, dentro dos limites (ADR-0026). A primeira traz os trechos mais parecidos; as seguintes
 * leem inteiros os documentos em que eles estão. Todas usam os grupos do perfil (ADR-0005).
 */
final class Pesquisa {

    private final BuscaDeTrechos busca;
    private final Perfil perfil;
    private final String pergunta;
    private final ParametrosDoRag parametros;
    private final InstantSource relogio;
    private final Instant prazo;
    /** Pela posição no documento: o mesmo trecho pode voltar em outra busca. */
    private final Map<String, Fonte> recuperados = new LinkedHashMap<>();
    private int buscas;
    private boolean cortada;

    /** @param inicio quando a pergunta chegou; o limite de tempo conta daqui */
    Pesquisa(BuscaDeTrechos busca, Perfil perfil, String pergunta, ParametrosDoRag parametros, Instant inicio, InstantSource relogio) {
        this.busca = busca;
        this.perfil = perfil;
        this.pergunta = pergunta;
        this.parametros = parametros;
        this.relogio = relogio;
        this.prazo = inicio.plus(parametros.limites().tempo());
    }

    /** Os trechos mais parecidos com a pergunta que passam do score mínimo. */
    List<Fonte> primeira() {
        buscas++;
        return guardar(busca.buscar(perfil, pergunta, perfil.gruposDeAcesso(), Optional.empty(), parametros.topK())).stream()
                .filter(f -> f.score() >= parametros.scoreMinimo()).toList();
    }

    /**
     * Troca os trechos achados pelos documentos deles, do que mais casou com a pergunta ao que menos casou, até os
     * limites. Do que não foi lido, ficam os trechos achados.
     */
    List<Fonte> ampliada(List<Fonte> achados) {
        LimitesDaPesquisa limites = parametros.limites();
        var contexto = new ArrayList<Fonte>();
        var lidos = new HashSet<String>();
        for (String documento : documentos(achados)) {
            int espaco = limites.trechos() - contexto.size();
            if (buscas >= limites.buscas() || relogio.instant().isAfter(prazo) || espaco == 0) {
                break;
            }
            buscas++;
            List<Fonte> doDocumento;
            try {
                // Um a mais diz se o documento coube.
                doDocumento = guardar(busca.buscar(
                        perfil, pergunta, perfil.gruposDeAcesso(), Optional.of(documento), espaco + 1));
            } catch (RuntimeException e) {
                ModeloFalhouException.relancarSeForaDoAr(e);
                // Os trechos já achados ainda podem responder. O erro já foi registrado por quem chamou o LiteLLM.
                break;
            }
            if (doDocumento.size() > espaco) {
                // Já não vai inteiro: deixa lugar para os trechos achados nos outros.
                cortada = true;
                espaco = Math.max(1, espaco - (int) naoLidos(achados, lidos).filter(f -> !f.idDoDocumento().equals(documento)).count());
            }
            doDocumento.stream().limit(espaco).sorted(Comparator.comparingInt(Fonte::indiceDoTrecho)).forEach(contexto::add);
            lidos.add(documento);
        }
        cortada |= lidos.isEmpty();
        naoLidos(achados, lidos).limit(limites.trechos() - contexto.size()).forEach(contexto::add);
        return contexto;
    }

    private static Stream<Fonte> naoLidos(List<Fonte> achados, Set<String> lidos) {
        return achados.stream().filter(f -> !lidos.contains(f.idDoDocumento()));
    }

    /** Um limite, ou uma falha, impediu de ler inteiro o documento que mais casou com a pergunta, ou outro que começou a ser lido. */
    boolean cortada() {
        return cortada;
    }

    /** Todos os trechos que as buscas trouxeram, também os que não foram ao modelo. */
    List<Fonte> recuperados() {
        return List.copyOf(recuperados.values());
    }

    private List<Fonte> guardar(List<Fonte> trechos) {
        trechos.forEach(f -> recuperados.putIfAbsent(f.idDoDocumento() + "/" + f.indiceDoTrecho(), f));
        return trechos;
    }

    private static List<String> documentos(List<Fonte> achados) {
        var pesos = new LinkedHashMap<String, Double>();
        achados.forEach(f -> pesos.merge(f.idDoDocumento(), f.score(), Double::sum));
        return pesos.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()).map(Map.Entry::getKey).toList();
    }
}
