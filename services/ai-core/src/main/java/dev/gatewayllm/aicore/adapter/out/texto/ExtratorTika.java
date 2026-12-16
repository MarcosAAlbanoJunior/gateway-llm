package dev.gatewayllm.aicore.adapter.out.texto;

import dev.gatewayllm.aicore.application.DocumentoSemTextoException;
import dev.gatewayllm.aicore.application.ExtratorDeTexto;
import dev.gatewayllm.aicore.application.TipoNaoSuportadoException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.tika.Tika;
import org.apache.tika.mime.MediaType;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.ExtractedTextFormatter;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;

/**
 * Extrai texto com o leitor Tika do Spring AI. O tipo é detectado pelo conteúdo (o nome só desempata),
 * porque o tipo declarado no upload varia com o cliente; só os tipos de {@link #TIPOS_ACEITOS} passam.
 * O texto sai com a estrutura que o arquivo tiver, no formato de {@link TextoComEstrutura}.
 */
public final class ExtratorTika implements ExtratorDeTexto {

    /** Texto puro, PDF e DOCX. Qualquer outro tipo é recusado. */
    public static final Set<String> TIPOS_ACEITOS = Set.of(
            "text/plain",
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    private final Tika tika = new Tika();

    @Override
    public String extrair(InputStream conteudo, String nomeDoArquivo) {
        byte[] bytes;
        try (conteudo) {
            bytes = conteudo.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String tipo = MediaType.parse(tika.detect(bytes, nomeDoArquivo)).getBaseType().toString();
        if (!TIPOS_ACEITOS.contains(tipo)) {
            throw new TipoNaoSuportadoException(tipo);
        }
        var recurso = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return nomeDoArquivo;
            }
        };
        List<Document> lidos;
        try {
            lidos = new TikaDocumentReader(recurso, new TextoComEstrutura(), ExtractedTextFormatter.defaults()).get();
        } catch (RuntimeException e) {
            // Cifrado ou corrompido: o leitor embrulha a TikaException. Para quem enviou, é um arquivo
            // sem texto que dê para extrair (422), não uma falha do servidor.
            throw new DocumentoSemTextoException(e);
        }
        return lidos.stream()
                .map(Document::getText)
                .filter(t -> t != null)
                .collect(Collectors.joining("\n"))
                .strip();
    }
}
