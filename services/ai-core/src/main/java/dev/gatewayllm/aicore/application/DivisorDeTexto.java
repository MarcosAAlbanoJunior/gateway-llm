package dev.gatewayllm.aicore.application;

import java.util.List;

/** Porta de saída: divide o texto de um documento em pedaços, na ordem do texto. */
public interface DivisorDeTexto {

    List<String> dividir(String texto);
}
