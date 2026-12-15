package io.github.rakshitsharma0402.dataorbit.app;

import java.nio.file.Path;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.application.DefaultDataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.CsvFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.JsonFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.JsonLimits;
import io.github.rakshitsharma0402.dataorbit.processing.infrastructure.DuckDbSettings;
import io.github.rakshitsharma0402.dataorbit.processing.infrastructure.ParquetFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;

/**
 * Registers the four v2 format providers: CSV (the V1 limits of {@code dataorbit.formats.csv.*} with a
 * declared dialect), JSON, JSON Lines and Parquet. Parquet runs on embedded DuckDB in
 * {@code dataorbit.processing.work-directory} (default {@code <storage root>/work/processing}) with
 * {@code dataorbit.processing.duckdb-memory-limit} and {@code dataorbit.processing.duckdb-threads};
 * inputs are capped at {@code dataorbit.ingestion.upload.max-bytes}.
 */
@Configuration(proxyBeanMethods = false)
class FormatsConfiguration {

    static final String WORK_DIRECTORY = "dataorbit.processing.work-directory";
    static final String MEMORY_LIMIT = "dataorbit.processing.duckdb-memory-limit";
    static final String THREADS = "dataorbit.processing.duckdb-threads";

    @Bean
    DuckDbSettings duckDbSettings(@Value("${dataorbit.storage.root}") String storageRoot,
            @Value("${" + WORK_DIRECTORY + ":}") String workDirectory,
            @Value("${" + MEMORY_LIMIT + ":256MB}") String memoryLimit,
            @Value("${" + THREADS + ":2}") int threads,
            @Value("${dataorbit.ingestion.upload.max-bytes}") long maxBytes) {
        Path work = workDirectory.isBlank() ? Path.of(storageRoot, "work", "processing") : Path.of(workDirectory);
        if (!work.isAbsolute()) {
            throw new InvalidStartupSettingException(WORK_DIRECTORY, "must be an absolute directory");
        }
        if (!memoryLimit.matches("[1-9][0-9]{0,5}(KB|MB|GB)")) {
            throw new InvalidStartupSettingException(MEMORY_LIMIT, "must look like 256MB");
        }
        if (threads < 1 || threads > 64) {
            throw new InvalidStartupSettingException(THREADS, "must be between 1 and 64");
        }
        return new DuckDbSettings(work, memoryLimit, threads, maxBytes);
    }

    @Bean
    DataFormats dataFormats(CsvValidationPolicy csvPolicy, DuckDbSettings duckDb) {
        return new DefaultDataFormats(List.of(
                new CsvFormatProvider(csvPolicy),
                JsonFormatProvider.json(JsonLimits.DEFAULTS),
                JsonFormatProvider.jsonLines(JsonLimits.DEFAULTS),
                new ParquetFormatProvider(duckDb)));
    }
}
