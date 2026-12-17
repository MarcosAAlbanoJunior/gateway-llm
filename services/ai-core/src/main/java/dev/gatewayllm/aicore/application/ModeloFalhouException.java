package dev.gatewayllm.aicore.application;

/** Falha numa chamada a um modelo, de chat ou de embedding. */
public class ModeloFalhouException extends RuntimeException {

    private final boolean foraDoAr;

    /** @param foraDoAr não adianta tentar outra chamada nesta pergunta (ADR-0027); tempo esgotado não conta */
    protected ModeloFalhouException(String mensagem, boolean foraDoAr) {
        super(mensagem);
        this.foraDoAr = foraDoAr;
    }

    public boolean foraDoAr() {
        return foraDoAr;
    }

    /** Para quem sabe seguir sem a chamada que falhou: com o modelo fora do ar, as próximas só fariam esperar. */
    static void relancarSeForaDoAr(RuntimeException e) {
        if (e instanceof ModeloFalhouException falha && falha.foraDoAr) {
            throw falha;
        }
    }
}
