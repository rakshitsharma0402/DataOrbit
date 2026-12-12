package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.util.List;
import java.util.Map;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;

/**
 * A path under {@code /api/v2} that no endpoint serves gets a problem document with
 * {@code RESOURCE_NOT_FOUND}, like every other {@code /api/v2} error. No controller handles such a
 * request, so {@link ApiExceptionHandler} (limited to the web controllers) never sees it; other
 * paths keep the framework's default answer.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiNotFoundHandler {

    public static final ErrorCode RESOURCE_NOT_FOUND =
            new ErrorCode("RESOURCE_NOT_FOUND", ErrorCategory.NOT_FOUND, "Resource not found");

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Map<String, Object>> notFound(NoResourceFoundException e, HttpServletRequest request)
            throws NoResourceFoundException {
        if (!request.getRequestURI().startsWith("/api/v2/")) {
            throw e; // not ours: the default handling answers
        }
        return Problems.response(request, RESOURCE_NOT_FOUND, "Nothing is served at this path.", null, List.of());
    }
}
