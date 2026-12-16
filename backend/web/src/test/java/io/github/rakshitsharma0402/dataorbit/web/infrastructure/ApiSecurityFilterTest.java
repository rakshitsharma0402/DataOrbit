package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService;
import io.github.rakshitsharma0402.dataorbit.identity.api.NewSession;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;

class ApiSecurityFilterTest {

    /** The failure drill "database interruption" (#127): the session lookup cannot reach the database. */
    @Test
    void aSessionStoreFailureAnswers503AsAProblemDocument() throws Exception {
        AuthenticationService unreachable = new AuthenticationService() {
            @Override
            public NewSession login(String username, String password, String clientAddress, CorrelationId correlationId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SessionResult authenticate(String token) {
                throw new IllegalStateException("FATAL: terminating connection; SELECT secret FROM x");
            }

            @Override
            public SessionResult check(String token) {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean csrfTokenMatches(String sessionToken, String csrfToken) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void logout(String token, CorrelationId correlationId) {
                throw new UnsupportedOperationException();
            }
        };
        ApiSecurityFilter filter = new ApiSecurityFilter(unreachable, "http://127.0.0.1:5173");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/workspaces");
        request.setCookies(new Cookie("DATAORBIT_SESSION", "token"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("\"code\":\"SERVICE_UNAVAILABLE\"")
                .doesNotContain("SELECT", "FATAL", "Exception");
        assertThat(chain.getRequest()).isNull();
    }
}
