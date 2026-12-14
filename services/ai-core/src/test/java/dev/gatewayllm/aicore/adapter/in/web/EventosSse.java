package dev.gatewayllm.aicore.adapter.in.web;

import java.util.ArrayList;
import java.util.List;

/** Lê um corpo {@code text/event-stream} inteiro em eventos (nome e dados). */
final class EventosSse {

    record Evento(String nome, String dados) {}

    private EventosSse() {}

    static List<Evento> ler(String corpo) {
        var eventos = new ArrayList<Evento>();
        for (String bloco : corpo.split("\n\n")) {
            String nome = "message";
            var dados = new StringBuilder();
            for (String linha : bloco.split("\n")) {
                if (linha.startsWith("event:")) {
                    nome = linha.substring(6).strip();
                } else if (linha.startsWith("data:")) {
                    if (!dados.isEmpty()) {
                        dados.append('\n');
                    }
                    dados.append(linha.substring(5).strip());
                }
            }
            if (!dados.isEmpty()) {
                eventos.add(new Evento(nome, dados.toString()));
            }
        }
        return eventos;
    }
}
