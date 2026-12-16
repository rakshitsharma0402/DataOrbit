package io.github.rakshitsharma0402.dataorbit.app;

import java.time.Clock;
import java.util.List;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.github.rakshitsharma0402.dataorbit.configuration.DataOrbitProperties;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService;
import io.github.rakshitsharma0402.dataorbit.kernel.api.IdempotencyStore;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiSecurityFilter;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CorrelationIdFilter;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.IdempotencyFilter;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.RetiredApiFilter;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.StrictJsonHttpMessageConverter;

/**
 * Wires the {@code web} module: its {@code /api/v2} controllers and exception handler, the filters
 * every request passes through, and strict JSON reading for {@code /api/v2} bodies.
 */
@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackages = "io.github.rakshitsharma0402.dataorbit.web")
class WebFoundationConfiguration implements WebMvcConfigurer {

    /** First filter of every request, so that every later log line of the request carries the ID. */
    @Bean
    FilterRegistrationBean<CorrelationIdFilter> correlationIdFilter() {
        FilterRegistrationBean<CorrelationIdFilter> registration = new FilterRegistrationBean<>(new CorrelationIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /** /api/v1 is retired: 410 API_VERSION_RETIRED for every request to it (ADR-0011). */
    @Bean
    FilterRegistrationBean<RetiredApiFilter> retiredApiFilter() {
        FilterRegistrationBean<RetiredApiFilter> registration = new FilterRegistrationBean<>(new RetiredApiFilter());
        registration.addUrlPatterns("/api/v1", "/api/v1/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }

    /** Authentication, CSRF and origin checks for /api/v2, right after the correlation ID. */
    @Bean
    FilterRegistrationBean<ApiSecurityFilter> apiSecurityFilter(AuthenticationService authentication,
            DataOrbitProperties properties) {
        FilterRegistrationBean<ApiSecurityFilter> registration =
                new FilterRegistrationBean<>(new ApiSecurityFilter(authentication, origin(properties)));
        registration.addUrlPatterns("/api/v2/*", "/actuator", "/actuator/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }

    /** Idempotency-Key replays for /api/v2 POSTs, after authentication so the key is per account. */
    @Bean
    FilterRegistrationBean<IdempotencyFilter> idempotencyFilter(IdempotencyStore store, Clock clock) {
        FilterRegistrationBean<IdempotencyFilter> registration = new FilterRegistrationBean<>(new IdempotencyFilter(store, clock));
        registration.addUrlPatterns("/api/v2/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        return registration;
    }

    /** The configured browser origin without a trailing slash, as browsers send it. */
    static String origin(DataOrbitProperties properties) {
        String origin = properties.allowedOrigin().toString();
        return origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
    }

    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        converters.addFirst(new StrictJsonHttpMessageConverter());
    }
}
