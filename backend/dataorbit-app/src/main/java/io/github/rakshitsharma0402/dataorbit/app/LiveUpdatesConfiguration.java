package io.github.rakshitsharma0402.dataorbit.app;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import io.github.rakshitsharma0402.dataorbit.configuration.DataOrbitProperties;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.LiveUpdates;

/**
 * Serves the live-update WebSocket at {@code /api/v2/ws} (specification 05, section 6). The
 * handshake passes the {@code /api/v2} security filter, and only the configured browser origin may
 * open it. The handler is also an outbox listener, so committed events reach it through the relay.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
class LiveUpdatesConfiguration {

    @Bean(destroyMethod = "close")
    LiveUpdates liveUpdates(AuthenticationService authentication, AccessControl access) {
        return new LiveUpdates(authentication, access);
    }

    @Bean
    WebSocketConfigurer liveUpdatesEndpoint(LiveUpdates liveUpdates, DataOrbitProperties properties) {
        return (WebSocketHandlerRegistry registry) -> registry.addHandler(liveUpdates, "/api/v2/ws")
                .addInterceptors(liveUpdates.handshake())
                .setAllowedOrigins(WebFoundationConfiguration.origin(properties));
    }
}
