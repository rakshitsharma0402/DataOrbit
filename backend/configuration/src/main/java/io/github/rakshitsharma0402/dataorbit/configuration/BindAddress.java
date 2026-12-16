package io.github.rakshitsharma0402.dataorbit.configuration;

import java.net.InetAddress;
import java.util.Locale;
import java.util.Objects;

/**
 * The validated address the backend's HTTP server binds to (ADR-0013).
 *
 * <p>Run directly, the backend must listen only on a loopback interface, as V1 did (handbook chapter
 * 17): passwords and session cookies must not cross a network without TLS. The value must be a literal
 * loopback IP such as {@code 127.0.0.1} or {@code ::1}. A host name such as {@code localhost} is
 * rejected because resolving it depends on the machine's name configuration. A missing value is
 * rejected too: without {@code server.address}, the server would listen on every network interface.
 *
 * <p>Behind the TLS proxy of the Docker Compose package ({@value #TLS_PROXY} set to {@code true}), any
 * literal IP is accepted, since the backend is reachable only on the internal container network, and
 * {@value #FORWARD_HEADERS} must be {@code native} so that requests forwarded over TLS count as secure
 * (session cookies are then {@code Secure}).
 *
 * @param address the bind address, never {@code null}
 * @param behindTlsProxy whether the TLS proxy is in front
 */
public record BindAddress(InetAddress address, boolean behindTlsProxy) {

    /** The Spring Boot property this value comes from. */
    public static final String PROPERTY = "server.address";

    /** The setting that declares the TLS reverse proxy in front of the backend. */
    public static final String TLS_PROXY = "dataorbit.web.tls-proxy";

    /** Spring Boot's setting for {@code X-Forwarded-*} headers, which the TLS proxy needs. */
    public static final String FORWARD_HEADERS = "server.forward-headers-strategy";

    public BindAddress {
        Objects.requireNonNull(address, "address");
        if (!behindTlsProxy && !address.isLoopbackAddress()) {
            throw new InvalidStartupSettingException(PROPERTY,
                    "must be a loopback address such as 127.0.0.1 or ::1 unless the TLS proxy is in front ("
                            + TLS_PROXY + ")");
        }
    }

    /**
     * Validates the raw setting values.
     *
     * @param value the configured bind address, possibly {@code null} or blank
     * @param tlsProxy the value of {@value #TLS_PROXY}, possibly {@code null} (meaning {@code false})
     * @param forwardHeaders the value of {@value #FORWARD_HEADERS}, possibly {@code null}
     * @return the validated bind address
     * @throws InvalidStartupSettingException if a value is missing or invalid, the address is not a
     *     literal IP, or it is not loopback without the TLS proxy
     */
    public static BindAddress parse(String value, String tlsProxy, String forwardHeaders) {
        boolean behindTlsProxy = parseFlag(tlsProxy);
        if (behindTlsProxy && (forwardHeaders == null
                || !forwardHeaders.strip().toLowerCase(Locale.ROOT).equals("native"))) {
            throw new InvalidStartupSettingException(FORWARD_HEADERS,
                    "must be native when the TLS proxy is in front (" + TLS_PROXY + ")");
        }
        if (value == null || value.isBlank()) {
            throw new InvalidStartupSettingException(
                    PROPERTY, "is required; set it to a loopback address such as 127.0.0.1");
        }
        InetAddress address;
        try {
            // ofLiteral never performs a DNS lookup; it accepts only IPv4 or IPv6 literals.
            address = InetAddress.ofLiteral(value.strip());
        } catch (IllegalArgumentException e) {
            throw new InvalidStartupSettingException(
                    PROPERTY, "must be a literal IP address such as 127.0.0.1, not a host name");
        }
        return new BindAddress(address, behindTlsProxy);
    }

    /** Validates {@value #TLS_PROXY} alone; {@code null} or blank is {@code false}. */
    public static boolean parseFlag(String tlsProxy) {
        if (tlsProxy == null || tlsProxy.isBlank()) {
            return false;
        }
        return switch (tlsProxy.strip().toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new InvalidStartupSettingException(TLS_PROXY, "must be true or false");
        };
    }
}
