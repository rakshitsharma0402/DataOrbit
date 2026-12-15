package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.HeaderKeys.comparisonKey;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** CSV-HDR-03: header equality is defined, not guessed. */
class HeaderKeysTest {

    @Test
    void csvHdr03_caseAndSurroundingWhitespaceDoNotMakeNamesDifferent() {
        assertThat(comparisonKey("  Email\t")).isEqualTo(comparisonKey("email"));
        assertThat(comparisonKey("NAME")).isEqualTo("name");
    }

    @Test
    void csvHdr03_canonicallyEquivalentSequencesAreTheSameName() {
        String composed = "café";
        String decomposed = "café";

        assertThat(comparisonKey(composed)).isEqualTo(comparisonKey(decomposed));
        assertThat(comparisonKey("CAFÉ")).isEqualTo(comparisonKey(composed));
    }

    @Test
    void lowerCasingIsLocaleIndependent() {
        assertThat(comparisonKey("TITLE")).isEqualTo("title");
        assertThat(comparisonKey("İd")).isEqualTo("i̇d");
    }

    @Test
    void noCompatibilityFoldingAccentRemovalOrConfusableMatching() {
        assertThat(comparisonKey("ﬁle")).isNotEqualTo(comparisonKey("file"));
        assertThat(comparisonKey("Ａ")).isNotEqualTo(comparisonKey("a"));
        assertThat(comparisonKey("café")).isNotEqualTo(comparisonKey("cafe"));
        assertThat(comparisonKey("а")).isNotEqualTo(comparisonKey("a"));
    }

    @Test
    void blankNamesHaveAnEmptyKey() {
        assertThat(comparisonKey("")).isEmpty();
        assertThat(comparisonKey(" \t ")).isEmpty();
        assertThat(comparisonKey(" ")).isEmpty();
    }

    @Test
    void theNameItselfIsNotChanged() {
        String name = " Mixed Case ";
        comparisonKey(name);
        assertThat(name).isEqualTo(" Mixed Case ");
    }
}
