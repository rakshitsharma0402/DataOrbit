package io.github.rakshitsharma0402.dataorbit.app;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import io.github.rakshitsharma0402.dataorbit.configuration.BindAddress;
import io.github.rakshitsharma0402.dataorbit.configuration.RetiredSettings;

/**
 * Validates startup settings that belong to Spring Boot rather than to {@code dataorbit.*}, and refuses
 * retired V1 setting names.
 *
 * <p>Spring creates this bean while the application context refreshes. That happens before the
 * embedded web server starts accepting connections, so an invalid bind address stops the
 * application before it listens on any port.
 */
@Configuration(proxyBeanMethods = false)
class StartupSettingsConfiguration {

    /** Also refuses V1 setting names that v2 renamed (specification 07, section 4), before any SQL runs. */
    @Bean
    BindAddress bindAddress(Environment environment) {
        RetiredSettings.requireNoneSet(environment::containsProperty);
        return BindAddress.parse(environment.getProperty(BindAddress.PROPERTY),
                environment.getProperty(BindAddress.TLS_PROXY), environment.getProperty(BindAddress.FORWARD_HEADERS));
    }
}
