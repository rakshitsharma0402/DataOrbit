package io.github.rakshitsharma0402.dataorbit.experiment.csv;

/** The ten diagnostic codes of handbook chapter 08. Only NO_DATA_RECORDS is a warning. */
public enum Code {
    EMPTY_FILE,
    INVALID_ENCODING,
    MALFORMED_CSV,
    EMPTY_HEADER,
    DUPLICATE_HEADER,
    INCONSISTENT_COLUMNS,
    FIELD_TOO_LARGE,
    RECORD_TOO_LARGE,
    TOO_MANY_COLUMNS,
    NO_DATA_RECORDS;

    public boolean isError() {
        return this != NO_DATA_RECORDS;
    }
}
