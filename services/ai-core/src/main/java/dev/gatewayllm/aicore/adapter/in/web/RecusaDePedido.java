package dev.gatewayllm.aicore.adapter.in.web;

import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Pedido de chat fora do contrato (§5.3): 400. Sem isto, o Spring registra no log o valor recusado, que é
 * texto do usuário ainda sem mascaramento (§6.1).
 */
@RestControllerAdvice(assignableTypes = ChatController.class)
class RecusaDePedido {

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, String>> pedidoInvalido() {
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", "pedido_invalido"));
    }
}
