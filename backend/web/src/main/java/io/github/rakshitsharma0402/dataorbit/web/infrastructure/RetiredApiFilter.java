package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.io.IOException;

import org.springframework.web.filter.OncePerRequestFilter;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * {@code /api/v1} is retired (ADR-0011, specification 05, section 1): every request to it, whatever
 * its method, gets {@code 410 Gone} with {@code API_VERSION_RETIRED}. Nothing behind this path is
 * served or read, and the body names neither a stored object nor a path.
 */
public final class RetiredApiFilter extends OncePerRequestFilter {

    public static final ErrorCode API_VERSION_RETIRED =
            new ErrorCode("API_VERSION_RETIRED", ErrorCategory.GONE, "API version retired");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException {
        Problems.write(request, response, API_VERSION_RETIRED,
                "This API version is no longer served. Use /api/v2 instead.");
    }
}
