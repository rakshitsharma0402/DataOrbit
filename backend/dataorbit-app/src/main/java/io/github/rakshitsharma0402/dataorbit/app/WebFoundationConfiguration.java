package io.github.rakshitsharma0402.dataorbit.app;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CorrelationIdFilter;

/** Wires the cross-cutting parts of the {@code web} module that every request passes through. */
@Configuration(proxyBeanMethods = false)
class WebFoundationConfiguration {

    /** First filter of every request, so that every later log line of the request carries the ID. */
    @Bean
    FilterRegistrationBean<CorrelationIdFilter> correlationIdFilter() {
        FilterRegistrationBean<CorrelationIdFilter> registration = new FilterRegistrationBean<>(new CorrelationIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
