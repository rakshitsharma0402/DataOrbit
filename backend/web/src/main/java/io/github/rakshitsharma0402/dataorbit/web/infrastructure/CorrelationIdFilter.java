package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.io.IOException;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;

/**
 * Gives every request a correlation ID (book section 7.11; specification 05, section 4). The ID is in
 * the logging context ({@value #MDC_KEY}) for the whole request, so every log line of the request
 * carries it, and is returned in the {@value #HEADER} response header so that a user can report it.
 *
 * <p>A client may send its own ID in the same header; only a canonical UUID is accepted, so the
 * header can never inject text into log lines. Anything else is replaced by a new ID.
 */
public final class CorrelationIdFilter extends OncePerRequestFilter {

    /** Request and response header. */
    public static final String HEADER = "X-Correlation-Id";

    /** Key of the correlation ID in the logging context (SLF4J MDC). */
    public static final String MDC_KEY = "correlationId";

    /** Request attribute holding the {@link CorrelationId} for the rest of the web layer. */
    public static final String ATTRIBUTE = CorrelationIdFilter.class.getName() + ".id";

    private static final Logger LOG = LoggerFactory.getLogger(CorrelationIdFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        CorrelationId id = fromHeader(request.getHeader(HEADER)).orElseGet(CorrelationId::random);
        request.setAttribute(ATTRIBUTE, id);
        response.setHeader(HEADER, id.toString());
        long started = System.nanoTime();
        try (MDC.MDCCloseable ignored = MDC.putCloseable(MDC_KEY, id.toString())) {
            chain.doFilter(request, response);
            if (LOG.isDebugEnabled()) {
                // Method, path and status only: never the query string or a body.
                LOG.debug("{} {} -> {} in {} ms", request.getMethod(), request.getRequestURI(), response.getStatus(),
                        (System.nanoTime() - started) / 1_000_000);
            }
        }
    }

    /** The request's correlation ID, as set by this filter. */
    public static Optional<CorrelationId> of(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof CorrelationId id ? Optional.of(id) : Optional.empty();
    }

    private static Optional<CorrelationId> fromHeader(String header) {
        if (header == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(CorrelationId.parse(header));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
