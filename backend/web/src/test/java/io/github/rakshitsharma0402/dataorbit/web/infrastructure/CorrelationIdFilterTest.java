package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void aNewIdIsInTheLoggingContextDuringTheRequestAndInTheResponse() throws Exception {
        AtomicReference<String> duringRequest = new AtomicReference<>();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/version");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
            @Override
            protected void service(jakarta.servlet.http.HttpServletRequest req, jakarta.servlet.http.HttpServletResponse res) {
                duringRequest.set(MDC.get(CorrelationIdFilter.MDC_KEY));
            }
        }));

        String header = response.getHeader(CorrelationIdFilter.HEADER);
        assertThat(header).isNotNull();
        assertThat(duringRequest.get()).isEqualTo(header);
        assertThat(CorrelationIdFilter.of(request)).contains(CorrelationId.parse(header));
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).as("cleared after the request").isNull();
    }

    @Test
    void aClientIdIsKeptOnlyIfItIsACanonicalUuid() throws Exception {
        String clientId = UUID.randomUUID().toString();
        assertThat(run(clientId)).isEqualTo(clientId);

        for (String forged : new String[] {"abc", "x\r\nINFO forged line", "1-1-1-1-1", ""}) {
            String used = run(forged);
            assertThat(used).isNotEqualTo(forged);
            assertThat(CorrelationId.parse(used)).isNotNull();
        }
    }

    private String run(String header) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/version");
        request.addHeader(CorrelationIdFilter.HEADER, header);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getHeader(CorrelationIdFilter.HEADER);
    }
}
