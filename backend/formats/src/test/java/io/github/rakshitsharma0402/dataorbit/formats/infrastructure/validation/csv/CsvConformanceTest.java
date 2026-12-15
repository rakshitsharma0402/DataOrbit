package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StagedFiles.DATASET;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StagedFiles.STAGED;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationRequest;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.CsvFixtures.Fixture;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * The production CSV conformance suite: every workbook fixture (handbook chapter 28) against
 * {@link StrictCsvFileValidator}, named by its verification catalog IDs CSV-ENC-01 to CSV-DIA-10
 * (chapter 25). Outcome, issues with lines, truncation and, where listed, the decoded logical
 * records with their starting lines must match exactly. The stream must be closed every time.
 */
class CsvConformanceTest {

    @TestFactory
    Stream<DynamicTest> workbook() {
        return CsvFixtures.all().stream().map(fixture -> DynamicTest.dynamicTest(fixture.displayName(), () -> check(fixture)));
    }

    @Test
    void everyCsvCatalogTestIdHasAFixture() {
        Set<String> covered = new TreeSet<>();
        CsvFixtures.all().forEach(fixture -> covered.addAll(fixture.catalogIds()));

        // CSV-DIA-10 error priority (DIA-A) and read failure (DIA-D) are tested in IssueCollectorTest
        // and StrictCsvFileValidatorTest.
        assertThat(covered).containsExactly(
                "CSV-BOM-02", "CSV-COL-09", "CSV-DIA-10", "CSV-ENC-01", "CSV-HDR-03", "CSV-HDR-04",
                "CSV-LIM-07", "CSV-LIM-08", "CSV-LIN-06", "CSV-QUO-05");
    }

    private static void check(Fixture fixture) throws IOException {
        StagedFiles staged = StagedFiles.of(fixture.bytes());
        List<String> records = new ArrayList<>();
        StrictCsvFileValidator validator = new StrictCsvFileValidator(
                staged, fixture.policy(), (line, fields) -> records.add(line + ":" + fields));

        ValidationResult result = validator.validate(new ValidationRequest(DATASET, STAGED));

        assertThat(result.outcome())
                .as("outcome")
                .isEqualTo(fixture.valid() ? ValidationOutcome.VALID : ValidationOutcome.INVALID);
        assertThat(result.issues()).as("issues").map(CsvConformanceTest::format).isEqualTo(fixture.issues());
        assertThat(result.issuesTruncated()).as("issuesTruncated").isEqualTo(fixture.truncated());
        if (fixture.records() != null) {
            assertThat(records).as("logical records").isEqualTo(fixture.records());
        }
        assertThat(staged.allClosed()).as("stream closed").isTrue();
    }

    private static String format(ValidationIssue issue) {
        return issue.code() + "@" + (issue.lineNumber() == null ? "?" : issue.lineNumber());
    }
}
