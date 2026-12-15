package dev.gatewayllm.aicore.application;

import java.io.InputStream;

/**
 * Porta de saída: tira o texto de um arquivo enviado (§5.1, passo 3.2). Só aceita os tipos que o
 * adapter lista; os outros lançam {@link TipoNaoSuportadoException}.
 */
public interface ExtratorDeTexto {

    String extrair(InputStream conteudo, String nomeDoArquivo);
}
