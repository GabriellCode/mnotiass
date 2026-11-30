package com.mnotiass.web;

import com.mnotiass.service.SecurityAuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private final SecurityAuditService auditService;

    public GlobalExceptionHandler(SecurityAuditService auditService) {
        this.auditService = auditService;
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        if (UUID.class.equals(ex.getRequiredType())) {
            String actor = request.getUserPrincipal() != null ? request.getUserPrincipal().getName() : "anonymous";
            auditService.record(
                    "INVALID_ID_PROBE",
                    "WARN",
                    actor,
                    request.getRemoteAddr(),
                    request.getRequestURI(),
                    "Sondagem com ID invalido ou fora do padrao UUID: valor='" + ex.getValue() + "'"
            );
            return build(HttpStatus.BAD_REQUEST, "INVALID_IDENTIFIER", "Identificador deve ser um UUID valido");
        }
        return build(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parametro invalido: " + ex.getName());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .findFirst()
                .orElse("Dados de entrada invalidos");
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", msg);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatus(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        return build(status, status.name(), ex.getReason() != null ? ex.getReason() : status.getReasonPhrase());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request
    ) {
        String actor = request.getUserPrincipal() != null ? request.getUserPrincipal().getName() : "anonymous";
        auditService.record(
                "PRIVILEGE_ESCALATION_BLOCKED",
                "HIGH",
                actor,
                request.getRemoteAddr(),
                request.getRequestURI(),
                "Acesso negado em nivel de metodo (@PreAuthorize)"
        );
        return build(HttpStatus.FORBIDDEN, "FORBIDDEN", "Acesso negado para este perfil");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneric(Exception ex) {
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Erro interno ao processar requisicao");
    }

    private ResponseEntity<Map<String, Object>> build(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        body.put("status", status.value());
        body.put("timestamp", Instant.now().toString());
        return ResponseEntity.status(status).body(body);
    }
}
