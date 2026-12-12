package io.github.rakshitsharma0402.dataorbit.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;

import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher(100_000, new SecureRandom());

    @Test
    void theHashCarriesItsParametersAndASaltAndVerifies() {
        String hash = hasher.hash("correct horse battery");

        assertThat(hash).startsWith("pbkdf2-sha256$100000$").doesNotContain("correct horse battery");
        assertThat(hasher.hash("correct horse battery")).as("salted").isNotEqualTo(hash);
        assertThat(hasher.matches("correct horse battery", hash)).isTrue();
        assertThat(hasher.matches("correct horse batterY", hash)).isFalse();
    }

    @Test
    void malformedStoredValuesNeverMatch() {
        for (String stored : new String[] {null, "", "plain", "pbkdf2-sha256$x$a$b", "md5$1$a$b",
                "pbkdf2-sha256$100000$c2FsdA$c2hvcnQ"}) {
            assertThat(hasher.matches("anything at all", stored)).as(stored).isFalse();
        }
    }

    @Test
    void hashesWithFewerIterationsNeedARehash() {
        String old = new PasswordHasher(100_000, new SecureRandom()).hash("a long password");
        PasswordHasher stronger = new PasswordHasher(120_000, new SecureRandom());

        assertThat(stronger.matches("a long password", old)).isTrue();
        assertThat(stronger.needsRehash(old)).isTrue();
        assertThat(stronger.needsRehash(stronger.hash("a long password"))).isFalse();
    }

    @Test
    void sessionTokensAreRandomAndTheCsrfTokenIsDerived() {
        SessionTokens tokens = new SessionTokens(new SecureRandom());
        String token = tokens.newToken();

        assertThat(SessionTokens.wellFormed(token)).isTrue();
        assertThat(tokens.newToken()).isNotEqualTo(token);
        assertThat(SessionTokens.csrfToken(token)).isEqualTo(SessionTokens.csrfToken(token)).isNotEqualTo(token);
        assertThat(SessionTokens.sha256Hex(token)).matches("[0-9a-f]{64}");
        assertThat(SessionTokens.wellFormed("short")).isFalse();
        assertThat(SessionTokens.wellFormed("x".repeat(42) + "\n")).isFalse();
    }
}
