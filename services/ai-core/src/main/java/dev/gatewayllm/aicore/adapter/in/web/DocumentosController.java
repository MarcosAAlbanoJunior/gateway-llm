package dev.gatewayllm.aicore.adapter.in.web;

import dev.gatewayllm.aicore.application.DocumentoIngerido;
import dev.gatewayllm.aicore.application.IngerirDocumento;
import dev.gatewayllm.aicore.application.NovoDocumento;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.GrupoForaDoAlcanceException;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * {@code POST /documents}: recebe o arquivo e o grupo de acesso e responde com o id do documento e a
 * quantidade de trechos gravados (§5.1). Por enquanto só texto puro.
 */
@RestController
class DocumentosController {

    private final IngerirDocumento ingerir;

    DocumentosController(IngerirDocumento ingerir) {
        this.ingerir = ingerir;
    }

    record Resposta(String documentId, int chunks) {}

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<?> enviar(
            @RequestParam("file") MultipartFile arquivo,
            @RequestParam("accessGroup") String nomeDoGrupo,
            @RequestParam(name = "title", required = false) String titulo,
            @AuthenticationPrincipal Jwt jwt)
            throws IOException {
        Solicitante solicitante = SolicitanteDoJwt.converter(jwt);
        Optional<GrupoDeAcesso> grupo = GrupoDeAcesso.doNome(nomeDoGrupo);
        if (grupo.isEmpty()) {
            return erro(HttpStatus.BAD_REQUEST, "grupo_invalido");
        }
        if (!textoPuro(arquivo.getContentType())) {
            return erro(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "tipo_nao_suportado");
        }
        String texto = new String(arquivo.getBytes(), StandardCharsets.UTF_8);
        DocumentoIngerido ingerido =
                ingerir.executar(solicitante, new NovoDocumento(tituloOuNomeDoArquivo(titulo, arquivo), grupo.get(), texto));
        return ResponseEntity.ok(new Resposta(ingerido.idDoDocumento(), ingerido.trechos()));
    }

    @ExceptionHandler(GrupoForaDoAlcanceException.class)
    ResponseEntity<Map<String, String>> foraDoAlcance() {
        return erro(HttpStatus.FORBIDDEN, "grupo_fora_do_alcance");
    }

    private static boolean textoPuro(String tipo) {
        if (tipo == null) {
            return false;
        }
        try {
            return MediaType.TEXT_PLAIN.includes(MediaType.parseMediaType(tipo));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String tituloOuNomeDoArquivo(String titulo, MultipartFile arquivo) {
        if (titulo != null && !titulo.isBlank()) {
            return titulo.strip();
        }
        String nome = arquivo.getOriginalFilename();
        return nome == null || nome.isBlank() ? "documento" : nome;
    }

    private static ResponseEntity<Map<String, String>> erro(HttpStatus status, String codigo) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", codigo));
    }
}
