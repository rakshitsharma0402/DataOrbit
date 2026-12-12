package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds the RFC 9457 problem documents of specification 05, section 4. Every field is safe by
 * construction: a fixed title per code, a detail written by the code that raised the error, never
 * an exception message from a library, a stack trace, SQL, a path or a secret.
 */
public final class Problems {

    /** {@code application/problem+json}. */
    public static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Problems() {
    }

    /** The HTTP status of an error category (specification 05, section 2.2). */
    public static HttpStatus status(ErrorCategory category) {
        return switch (category) {
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case GONE -> HttpStatus.GONE;
            case PRECONDITION_REQUIRED -> HttpStatus.PRECONDITION_REQUIRED;
            case TOO_LARGE -> HttpStatus.CONTENT_TOO_LARGE;
            case UNSUPPORTED_MEDIA_TYPE -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case UNPROCESSABLE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case INTERNAL -> HttpStatus.INTERNAL_SERVER_ERROR;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    /** The problem document body. */
    public static Map<String, Object> body(ErrorCode code, String detail, CorrelationId correlationId,
            ResourceRef resource, List<FieldError> fieldErrors) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "urn:dataorbit:error:" + code.code());
        body.put("title", code.title());
        body.put("status", status(code.category()).value());
        body.put("detail", detail);
        body.put("code", code.code());
        body.put("correlationId", correlationId == null ? null : correlationId.toString());
        if (resource != null) {
            body.put("resource", Map.of("type", resource.type(), "id", resource.id().toString()));
        }
        body.put("fieldErrors", fieldErrors.stream()
                .map(error -> Map.of("field", error.field(), "code", error.code(), "message", error.message()))
                .toList());
        return body;
    }

    /** A problem response for a controller or exception handler. */
    public static ResponseEntity<Map<String, Object>> response(HttpServletRequest request, ErrorCode code, String detail,
            ResourceRef resource, List<FieldError> fieldErrors) {
        return ResponseEntity.status(status(code.category()))
                .contentType(PROBLEM_JSON)
                .body(body(code, detail, CorrelationIdFilter.of(request).orElse(null), resource, fieldErrors));
    }

    /** Writes a problem response directly, for filters that answer before any controller. */
    public static void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code, String detail)
            throws IOException {
        response.setStatus(status(code.category()).value());
        response.setContentType(PROBLEM_JSON.toString());
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(JSON.writeValueAsString(
                body(code, detail, CorrelationIdFilter.of(request).orElse(null), null, List.of())));
    }
}
