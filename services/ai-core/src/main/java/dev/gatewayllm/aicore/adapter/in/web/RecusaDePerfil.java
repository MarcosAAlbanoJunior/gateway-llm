package dev.gatewayllm.aicore.adapter.in.web;

import dev.gatewayllm.aicore.domain.PerfilInvalidoException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Token válido sem exatamente um perfil: 403, antes de abrir o stream (ADR-0010). */
@RestControllerAdvice
class RecusaDePerfil {

    @ExceptionHandler(PerfilInvalidoException.class)
    ResponseEntity<Map<String, String>> perfilInvalido() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", "perfil_invalido"));
    }
}
