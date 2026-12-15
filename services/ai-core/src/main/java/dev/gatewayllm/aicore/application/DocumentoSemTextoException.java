package dev.gatewayllm.aicore.application;

/** O arquivo não tem texto extraível (ex.: PDF só com imagem, cifrado ou corrompido); nada é gravado. */
public final class DocumentoSemTextoException extends RuntimeException {

    public DocumentoSemTextoException() {
        super("o documento não tem texto extraível");
    }

    public DocumentoSemTextoException(Throwable causa) {
        super("o documento não tem texto extraível", causa);
    }
}
