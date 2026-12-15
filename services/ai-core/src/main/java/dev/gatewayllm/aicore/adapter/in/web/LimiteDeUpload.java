package dev.gatewayllm.aicore.adapter.in.web;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * Upload acima de {@code UPLOAD_MAX_BYTES} vira 413 em JSON. Fica num advice porque o multipart é lido
 * antes de o controller ser escolhido, onde o {@code @ExceptionHandler} dele não alcança.
 */
@RestControllerAdvice
class LimiteDeUpload {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, String>> acimaDoLimite() {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(Map.of("error", "arquivo_grande_demais"));
    }
}
