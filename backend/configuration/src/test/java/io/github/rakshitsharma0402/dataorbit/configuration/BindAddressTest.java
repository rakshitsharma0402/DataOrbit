package io.github.rakshitsharma0402.dataorbit.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class BindAddressTest {

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.0.0.2", "::1", " 127.0.0.1 "})
    void acceptsLiteralLoopbackAddresses(String value) {
        assertThat(BindAddress.parse(value, null, null).address().isLoopbackAddress()).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsMissingAddress(String value) {
        assertThatThrownBy(() -> BindAddress.parse(value, null, null))
                .isInstanceOf(InvalidStartupSettingException.class)
                .hasMessageContaining("'server.address'")
                .hasMessageContaining("is required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0.0.0", "::", "192.168.1.10", "10.0.0.1", "8.8.8.8"})
    void rejectsNonLoopbackAddresses(String value) {
        assertThatThrownBy(() -> BindAddress.parse(value, null, null))
                .isInstanceOf(InvalidStartupSettingException.class)
                .hasMessageContaining("must be a loopback address");
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "example.com", "127.0.0.1:8080", "not an address"})
    void rejectsHostNamesAndMalformedValues(String value) {
        assertThatThrownBy(() -> BindAddress.parse(value, null, null))
                .isInstanceOf(InvalidStartupSettingException.class)
                .hasMessageContaining("not a host name");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0.0.0", "my-secret-host"})
    void errorMessageNeverEchoesTheRejectedValue(String value) {
        assertThatThrownBy(() -> BindAddress.parse(value, null, null))
                .isInstanceOf(InvalidStartupSettingException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0.0.0", "::", "172.18.0.5"})
    void behindTheTlsProxyAnyLiteralAddressIsAccepted(String value) {
        BindAddress bind = BindAddress.parse(value, "true", "NATIVE");
        assertThat(bind.behindTlsProxy()).isTrue();
        assertThat(bind.address()).isEqualTo(java.net.InetAddress.ofLiteral(value));
    }

    @Test
    void behindTheTlsProxyHostNamesAreStillRejected() {
        assertThatThrownBy(() -> BindAddress.parse("dataorbit-api", "true", "native"))
                .isInstanceOf(InvalidStartupSettingException.class)
                .hasMessageContaining("not a host name");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"none", "framework"})
    void theTlsProxyNeedsForwardedHeaders(String strategy) {
        assertThatThrownBy(() -> BindAddress.parse("0.0.0.0", "true", strategy))
                .isInstanceOf(InvalidStartupSettingException.class)
                .hasMessageContaining("'server.forward-headers-strategy'")
                .hasMessageContaining("must be native");
    }

    @Test
    void theProxyFlagMustBeABoolean() {
        assertThatThrownBy(() -> BindAddress.parse("127.0.0.1", "yes", "native"))
                .isInstanceOf(InvalidStartupSettingException.class)
                .hasMessageContaining("'dataorbit.web.tls-proxy'");
        assertThat(BindAddress.parse("127.0.0.1", "false", null).behindTlsProxy()).isFalse();
    }
}
