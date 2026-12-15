package dev.gatewayllm.aicore.application;

/** Arquivo de um tipo que a ingestão não lê (ex.: planilha, imagem). */
public final class TipoNaoSuportadoException extends RuntimeException {

    public TipoNaoSuportadoException(String tipo) {
        super("tipo de arquivo não suportado: " + tipo);
    }
}
