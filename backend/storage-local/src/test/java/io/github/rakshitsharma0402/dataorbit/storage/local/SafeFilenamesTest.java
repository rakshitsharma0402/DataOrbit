package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SafeFilenamesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "sales.csv                  | sales.csv",
        "../../etc/passwd           | passwd",
        "/abs/path/report.csv       | report.csv",
        "C:\\Users\\me\\data.csv    | data.csv",
        "..\\..\\windows\\x.csv     | x.csv",
        "'  spaced name.csv  '      | spaced name.csv",
        "...hidden.csv...           | hidden.csv",
        "Ünïcödé — daten.csv        | Ünïcödé — daten.csv",
    })
    void sanitizes(String original, String expected) {
        assertThat(SafeFilenames.sanitize(original)).isEqualTo(expected);
    }

    @Test
    void replacesReservedCharacters() {
        assertThat(SafeFilenames.sanitize("q1<>:\"|?*.csv")).isEqualTo("q1_______.csv");
    }

    @Test
    void dropsControlAndInvisibleFormatCharacters() {
        assertThat(SafeFilenames.sanitize("a\u0000b\nc\u007f\u0085.csv")).isEqualTo("abc.csv");
        // A right-to-left override could make "invoice\u202Evsc.exe" look like "invoiceexe.csv".
        assertThat(SafeFilenames.sanitize("invoice\u202Evsc.exe")).isEqualTo("invoicevsc.exe");
        assertThat(SafeFilenames.sanitize("zero\u200Bwidth.csv")).isEqualTo("zerowidth.csv");
    }

    @Test
    void normalizesToNfc() {
        String decomposed = "cafe\u0301.csv";

        assertThat(SafeFilenames.sanitize(decomposed)).isEqualTo("caf\u00e9.csv");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", ".", "..", "dir/", "a/..", "\u0000\u0001", "C:\\"})
    void fallsBackWhenNothingSafeIsLeft(String original) {
        assertThat(SafeFilenames.sanitize(original)).isEqualTo(SafeFilenames.FALLBACK);
    }

    @Test
    void cutsLongNamesToTheByteLimitWithoutSplittingCharacters() {
        String ascii = SafeFilenames.sanitize("a".repeat(300) + ".csv");
        String multibyte = SafeFilenames.sanitize("é".repeat(200));

        assertThat(ascii.getBytes(StandardCharsets.UTF_8)).hasSize(255);
        assertThat(multibyte).isEqualTo("é".repeat(127));
        assertThat(multibyte.getBytes(StandardCharsets.UTF_8)).hasSize(254);
    }

    @Test
    void neverReturnsAPathSeparatorOrReservedCharacter() {
        String result = SafeFilenames.sanitize("x/y\\z<>:\"|?*");

        assertThat(result).doesNotContainAnyWhitespaces().doesNotContain("/", "\\", "<", ">", ":", "\"", "|", "?", "*");
    }
}
