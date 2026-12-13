package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import io.github.rakshitsharma0402.dataorbit.identity.api.LoginRateLimitedException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;

/**
 * Maps every failure of a {@code /api/v2} controller to a safe problem document (specification 05,
 * section 4). Library exception messages are never passed on: each case has its own fixed detail.
 */
@RestControllerAdvice(basePackages = "io.github.rakshitsharma0402.dataorbit.web")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    static final ErrorCode METHOD_NOT_ALLOWED =
            new ErrorCode("METHOD_NOT_ALLOWED", ErrorCategory.INVALID_REQUEST, "Method not allowed");
    static final ErrorCode UNSUPPORTED_MEDIA_TYPE =
            new ErrorCode("UNSUPPORTED_MEDIA_TYPE", ErrorCategory.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type");

    @ExceptionHandler(LoginRateLimitedException.class)
    ResponseEntity<Map<String, Object>> rateLimited(LoginRateLimitedException e, HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> problem = Problems.response(request, e.errorCode(), e.getMessage(), null, List.of());
        return ResponseEntity.status(problem.getStatusCode())
                .headers(problem.getHeaders())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfter().toSeconds()))
                .body(problem.getBody());
    }

    @ExceptionHandler(InvalidRequestException.class)
    ResponseEntity<Map<String, Object>> invalid(InvalidRequestException e, HttpServletRequest request) {
        return Problems.response(request, e.errorCode(), e.getMessage(), null, e.fieldErrors());
    }

    /** A pipeline definition that failed validation: one field error per problem, with its JSON Pointer. */
    @ExceptionHandler(io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineDefinitionInvalidException.class)
    ResponseEntity<Map<String, Object>> definitionInvalid(
            io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineDefinitionInvalidException e,
            HttpServletRequest request) {
        return Problems.response(request, e.errorCode(), e.getMessage(), null, e.fieldErrors());
    }

    /** Content that failed its format check: the problem document also lists the bounded issues. */
    @ExceptionHandler(io.github.rakshitsharma0402.dataorbit.catalog.api.VersionContentInvalidException.class)
    ResponseEntity<Map<String, Object>> contentInvalid(
            io.github.rakshitsharma0402.dataorbit.catalog.api.VersionContentInvalidException e,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> problem =
                Problems.response(request, e.errorCode(), e.getMessage(), null, List.of());
        Map<String, Object> body = new java.util.LinkedHashMap<>(problem.getBody());
        body.put("issues", e.issues().stream().map(issue -> {
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("code", issue.code());
            item.put("severity", issue.severity().name());
            item.put("message", issue.message());
            item.put("line", issue.lineNumber());
            return item;
        }).toList());
        body.put("issuesTruncated", e.issuesTruncated());
        return ResponseEntity.status(problem.getStatusCode()).contentType(Problems.PROBLEM_JSON).body(body);
    }

    @ExceptionHandler(DataOrbitException.class)
    ResponseEntity<Map<String, Object>> domain(DataOrbitException e, HttpServletRequest request) {
        return Problems.response(request, e.errorCode(), e.getMessage(), e.resource().orElse(null), List.of());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, MissingRequestHeaderException.class})
    ResponseEntity<Map<String, Object>> unreadable(Exception e, HttpServletRequest request) {
        return Problems.response(request, KernelErrors.INVALID_REQUEST,
                "The request is malformed, has unknown fields or has invalid values.", null, List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String, Object>> method(HttpRequestMethodNotSupportedException e, HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> problem =
                Problems.response(request, METHOD_NOT_ALLOWED, "This method is not allowed here.", null, List.of());
        return ResponseEntity.status(405).headers(problem.getHeaders()).body(withStatus(problem.getBody(), 405));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, Object>> mediaType(HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return Problems.response(request, UNSUPPORTED_MEDIA_TYPE, "Send the request body as application/json.",
                null, List.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unexpected(Exception e, HttpServletRequest request) {
        LOG.error("Unexpected API failure", e);
        return Problems.response(request, KernelErrors.INTERNAL_ERROR, "Something went wrong. Report the correlation ID.",
                null, List.of());
    }

    private static Map<String, Object> withStatus(Map<String, Object> body, int status) {
        Map<String, Object> copy = new java.util.LinkedHashMap<>(body);
        copy.put("status", status);
        return copy;
    }
}
