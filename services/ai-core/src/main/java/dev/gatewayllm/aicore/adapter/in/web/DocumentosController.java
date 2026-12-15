package dev.gatewayllm.aicore.adapter.in.web;

import dev.gatewayllm.aicore.application.DocumentoIngerido;
import dev.gatewayllm.aicore.application.DocumentoSemTextoException;
import dev.gatewayllm.aicore.application.IngerirDocumento;
import dev.gatewayllm.aicore.application.NovoDocumento;
import dev.gatewayllm.aicore.application.TipoNaoSuportadoException;
import dev.gatewayllm.aicore.domain.GrupoDeAcesso;
import dev.gatewayllm.aicore.domain.GrupoForaDoAlcanceException;
import dev.gatewayllm.aicore.domain.Solicitante;
import java.io.IOException;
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
 * {@code POST /documents}: recebe o arquivo (texto, PDF ou DOCX) e o grupo de acesso e responde com o
 * id do documento e a quantidade de trechos gravados (§5.1). Grupo ausente ou desconhecido: 400; tipo
 * fora da lista: 415; arquivo sem texto extraível: 422. Acima de {@code UPLOAD_MAX_BYTES}: 413, em
 * {@link LimiteDeUpload}.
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
            @RequestParam(name = "accessGroup", required = false) String nomeDoGrupo,
            @RequestParam(name = "title", required = false) String titulo,
            @AuthenticationPrincipal Jwt jwt)
            throws IOException {
        Solicitante solicitante = SolicitanteDoJwt.converter(jwt);
        Optional<GrupoDeAcesso> grupo = nomeDoGrupo == null ? Optional.empty() : GrupoDeAcesso.doNome(nomeDoGrupo);
        if (grupo.isEmpty()) {
            return erro(HttpStatus.BAD_REQUEST, "grupo_invalido");
        }
        String nome = nomeDoArquivo(arquivo);
        DocumentoIngerido ingerido = ingerir.executar(
                solicitante, new NovoDocumento(tituloOu(titulo, nome), grupo.get(), nome, arquivo.getInputStream()));
        return ResponseEntity.ok(new Resposta(ingerido.idDoDocumento(), ingerido.trechos()));
    }

    @ExceptionHandler(GrupoForaDoAlcanceException.class)
    ResponseEntity<Map<String, String>> foraDoAlcance() {
        return erro(HttpStatus.FORBIDDEN, "grupo_fora_do_alcance");
    }

    @ExceptionHandler(TipoNaoSuportadoException.class)
    ResponseEntity<Map<String, String>> tipoNaoSuportado() {
        return erro(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "tipo_nao_suportado");
    }

    @ExceptionHandler(DocumentoSemTextoException.class)
    ResponseEntity<Map<String, String>> semTexto() {
        return erro(HttpStatus.UNPROCESSABLE_CONTENT, "documento_sem_texto");
    }

    private static String nomeDoArquivo(MultipartFile arquivo) {
        String nome = arquivo.getOriginalFilename();
        return nome == null || nome.isBlank() ? "documento" : nome;
    }

    private static String tituloOu(String titulo, String nomeDoArquivo) {
        return titulo != null && !titulo.isBlank() ? titulo.strip() : nomeDoArquivo;
    }

    private static ResponseEntity<Map<String, String>> erro(HttpStatus status, String codigo) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", codigo));
    }
}
