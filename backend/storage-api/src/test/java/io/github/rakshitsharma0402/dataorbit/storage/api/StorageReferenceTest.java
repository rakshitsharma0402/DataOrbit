package io.github.rakshitsharma0402.dataorbit.storage.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StorageReferenceTest {

    private static final String STAGED_KEY =
            "staging/0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10/5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e.csv";

    @Test
    void acceptsAnAdr0003StagingKey() {
        StorageReference reference = new StorageReference("local", STAGED_KEY);

        assertThat(reference.provider()).isEqualTo("local");
        assertThat(reference.objectKey()).isEqualTo(STAGED_KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"hot/a.csv", "a", "quarantine/x/y.csv.part", "a..b/c", ".hidden/x", "x/..y"})
    void acceptsKeysWhoseSegmentsAreNotDotOrDotDot(String key) {
        assertThat(new StorageReference("local", key).objectKey()).isEqualTo(key);
    }

    @Test
    void isAValueComparedByContent() {
        assertThat(new StorageReference("local", "hot/a.csv")).isEqualTo(new StorageReference("local", "hot/a.csv"));
        assertThat(new StorageReference("local", "hot/a.csv")).isNotEqualTo(new StorageReference("local", "hot/b.csv"));
    }

    @Test
    void rejectsNulls() {
        assertThatThrownBy(() -> new StorageReference(null, "hot/a.csv"))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("provider");
        assertThatThrownBy(() -> new StorageReference("local", null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("objectKey");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "Local", "1local", "-local", "lo cal", "local_disk", "lócal"})
    void rejectsMalformedProviders(String provider) {
        assertThatThrownBy(() -> new StorageReference(provider, "hot/a.csv"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("provider must be");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "..", "../etc/passwd", "staging/../../secret", "staging/..", ".", "./a", "a/./b",
    })
    void rejectsDotAndDotDotSegments(String key) {
        assertThatThrownBy(() -> new StorageReference("local", key))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("objectKey must not contain '.' or '..' segments");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/passwd", "/", "staging/", "a//b", "a/"})
    void rejectsAbsoluteKeysAndEmptySegments(String key) {
        assertThatThrownBy(() -> new StorageReference("local", key))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("objectKey must not start or end with '/' or contain an empty segment");
    }

    @ParameterizedTest
    @ValueSource(strings = {"staging\\a.csv", "..\\..\\windows", "C:\\data"})
    void rejectsBackslashes(String key) {
        assertThatThrownBy(() -> new StorageReference("local", key))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("objectKey must not contain a backslash");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\u0000.csv", "a\n.csv", "a\r", "\u007f", "hot/a\u0085"})
    void rejectsControlCharacters(String key) {
        assertThatThrownBy(() -> new StorageReference("local", key))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("objectKey must not contain control characters");
    }

    @Test
    void rejectsAnEmptyKey() {
        assertThatThrownBy(() -> new StorageReference("local", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("objectKey must not be empty");
    }

    @Test
    void neverRepeatsTheRejectedKeyInItsMessage() {
        assertThatThrownBy(() -> new StorageReference("local", "../secret-name"))
                .message()
                .doesNotContain("secret-name");
    }
}
