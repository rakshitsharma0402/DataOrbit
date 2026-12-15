package io.github.rakshitsharma0402.dataorbit.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RetiredSettingsTest {

    @Test
    void startsWhenNoRetiredSettingIsPresent() {
        assertThatCode(() -> RetiredSettings.requireNoneSet(Set.of("dataorbit.web.allowed-origin")::contains))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            dataorbit.upload.max-bytes                     | dataorbit.ingestion.upload.max-bytes
            dataorbit.validation.max-field-utf16-code-units | dataorbit.formats.csv.max-field-utf16-code-units
            dataorbit.validation.max-record-bytes          | dataorbit.formats.csv.max-record-bytes
            dataorbit.validation.max-columns               | dataorbit.formats.csv.max-columns
            dataorbit.validation.max-reported-issues       | dataorbit.formats.csv.max-reported-issues
            dataorbit.classification.hot-max-bytes         | dataorbit.storage.classification.hot-max-bytes
            dataorbit.classification.warm-max-bytes        | dataorbit.storage.classification.warm-max-bytes
            dataorbit.maintenance.enabled                  | dataorbit.execution.maintenance.enabled
            dataorbit.maintenance.interval                 | dataorbit.execution.maintenance.interval
            dataorbit.frontend-origin                      | dataorbit.web.allowed-origin
            """)
    void aRetiredSettingStopsStartupAndNamesItsReplacement(String retired, String replacement) {
        assertThatThrownBy(() -> RetiredSettings.requireNoneSet(Set.of(retired)::contains))
                .isInstanceOf(InvalidStartupSettingException.class)
                .hasMessage("Invalid startup setting '" + retired
                        + "': is a V1 setting that v2 no longer reads; use " + replacement + " instead");
        assertThat(RetiredSettings.RENAMED).containsEntry(retired, replacement);
    }

    @Test
    void everyV1SettingOfSpecification07IsListed() {
        assertThat(RetiredSettings.RENAMED).hasSize(10);
    }
}
