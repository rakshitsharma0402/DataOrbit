package io.github.rakshitsharma0402.dataorbit.storage.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ChecksTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "0000000000000000000000000000000000000000000000000000000000000000",
        "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
    })
    void acceptsSixtyFourLowercaseHexCharacters(String value) {
        assertThat(Checks.requireSha256(value, "sha")).isEqualTo(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b85",
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b8555",
        "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855",
        "g3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        " e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b85",
    })
    void rejectsAnythingElse(String value) {
        assertThatThrownBy(() -> Checks.requireSha256(value, "sha"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sha must be 64 lowercase hexadecimal characters");
    }

    @Test
    void rejectsANullChecksumByName() {
        assertThatThrownBy(() -> Checks.requireSha256(null, "sha"))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("sha");
    }

    @Test
    void sizeChecksDistinguishZero() {
        assertThat(Checks.requireNonNegative(0, "n")).isZero();
        assertThatThrownBy(() -> Checks.requireNonNegative(-1, "n")).hasMessage("n must not be negative");
        assertThat(Checks.requirePositive(1, "n")).isOne();
        assertThatThrownBy(() -> Checks.requirePositive(0, "n")).hasMessage("n must be positive");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t"})
    void rejectsBlankText(String value) {
        assertThatThrownBy(() -> Checks.requireNotBlank(value, "name")).hasMessage("name must not be blank");
    }
}
