package io.github.rakshitsharma0402.dataorbit.configuration;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * DataOrbit's own startup settings, bound once from the {@code dataorbit.*} properties.
 *
 * <p>The record is immutable and validated in its constructor, so an instance can never hold an
 * invalid value. A missing or invalid setting fails startup (handbook chapter 14). Other groups of
 * settings have their own records, such as {@link StorageProperties} for {@code dataorbit.storage.*}.
 *
 * @param allowedOrigin the one browser origin the backend accepts (CORS), for example
 *     {@code http://localhost:5173}. It must have no path, query, fragment or user information. Run
 *     directly, it must use http or https and point at a loopback host; behind the TLS proxy it is the
 *     public origin of the deployment and must use https.
 * @param tlsProxy whether the TLS reverse proxy of the Docker Compose package is in front
 *     ({@code dataorbit.web.tls-proxy}, ADR-0013; see {@link BindAddress})
 */
@ConfigurationProperties(prefix = "dataorbit.web")
public record DataOrbitProperties(URI allowedOrigin, boolean tlsProxy) {

    static final String ALLOWED_ORIGIN = "dataorbit.web.allowed-origin";

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    public DataOrbitProperties {
        validateFrontendOrigin(allowedOrigin, tlsProxy);
    }

    private static void validateFrontendOrigin(URI origin, boolean tlsProxy) {
        if (origin == null) {
            throw new InvalidStartupSettingException(
                    ALLOWED_ORIGIN, "is required, for example http://localhost:5173");
        }
        String scheme = origin.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new InvalidStartupSettingException(ALLOWED_ORIGIN, "must use http or https");
        }
        String host = origin.getHost();
        if (tlsProxy) {
            if (!scheme.equalsIgnoreCase("https") || host == null) {
                throw new InvalidStartupSettingException(
                        ALLOWED_ORIGIN, "must be an https origin when the TLS proxy is in front");
            }
        } else if (host == null || !LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
            throw new InvalidStartupSettingException(
                    ALLOWED_ORIGIN, "must point at localhost, 127.0.0.1 or [::1]");
        }
        boolean hasPath = origin.getRawPath() != null && !origin.getRawPath().isEmpty();
        if (origin.getRawUserInfo() != null || hasPath
                || origin.getRawQuery() != null || origin.getRawFragment() != null) {
            throw new InvalidStartupSettingException(
                    ALLOWED_ORIGIN, "must be an origin only: scheme, host and optional port");
        }
    }
}
