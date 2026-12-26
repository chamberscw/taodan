package com.loomai.control.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/** RFC 9457 Problem Details for every expected error. */
@RestControllerAdvice
public class ProblemDetailsAdvisor {
    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAdvisor.class);

    public record Problem(String type, String title, int status, String detail, String code,
                          String traceId, boolean retryable, Object details) {}

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Problem> api(ApiException ex, HttpServletRequest request) {
        return response(ex.status(), ex.code(), ex.status().getReasonPhrase(), ex.getMessage(),
                ex.retryable(), ex.details(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Problem> invalid(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<Map<String, String>> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(this::fieldError).toList();
        return response(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid request",
                "One or more request fields are invalid", false, Map.of("fields", fields), request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Problem> unreadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "INVALID_JSON", "Invalid request body",
                "The request body is not valid JSON for this endpoint", false, null, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Problem> unexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception for traceId={}", request.getAttribute(RequestIdFilter.ATTRIBUTE), ex);
        SQLException sql = sqlCause(ex);
        if (sql != null) {
            int code = sql.getErrorCode();
            // 1114 table is full / 1021 disk full / 3 error writing file: the MySQL data volume is exhausted.
            if (code == 1114 || code == 1021 || code == 3) {
                return response(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_STORAGE_FULL", "Storage exhausted",
                        "数据库存储空间不足（MySQL " + code + "），请清理磁盘空间后重试", true, null, request);
            }
            // 1205 lock wait timeout / 1213 deadlock: a concurrent writer held the row or the disk stalled.
            if (code == 1205 || code == 1213) {
                return response(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_LOCK_TIMEOUT", "Database busy",
                        "数据库写锁等待超时（MySQL " + code + "），请稍后重试", true, null, request);
            }
            if (code == 1040 || code == 1041) {
                return response(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_UNAVAILABLE", "Database unavailable",
                        "数据库连接数或内存不足（MySQL " + code + "），请稍后重试", true, null, request);
            }
        }
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Internal error",
                "An unexpected error occurred", true, null, request);
    }

    /** Innermost SQLException in the cause chain (jOOQ/Spring wrap the driver exception). */
    private SQLException sqlCause(Throwable error) {
        SQLException found = null;
        for (Throwable current = error; current != null && current != current.getCause(); current = current.getCause()) {
            if (current instanceof SQLException sql) found = sql;
        }
        return found;
    }

    private Map<String, String> fieldError(FieldError e) {
        return Map.of("field", e.getField(), "message", String.valueOf(e.getDefaultMessage()));
    }

    private ResponseEntity<Problem> response(HttpStatus status, String code, String title, String detail,
                                            boolean retryable, Object details, HttpServletRequest request) {
        String traceId = String.valueOf(request.getAttribute(RequestIdFilter.ATTRIBUTE));
        Problem body = new Problem("https://loom.dev/problems/" + code.toLowerCase().replace('_', '-'),
                title, status.value(), detail, code, traceId, retryable, details);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }
}
