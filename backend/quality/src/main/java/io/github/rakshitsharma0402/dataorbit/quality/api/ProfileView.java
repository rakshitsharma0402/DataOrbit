package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * The basic profile of one asset version.
 *
 * @param versionId  the version
 * @param rowCount   its number of records
 * @param columns    one profile per column, in file order
 * @param profiledAt when it was recorded
 */
public record ProfileView(AssetVersionId versionId, long rowCount, List<ColumnProfile> columns, Instant profiledAt) {

    public ProfileView {
        Objects.requireNonNull(versionId, "versionId");
        columns = List.copyOf(columns);
        Objects.requireNonNull(profiledAt, "profiledAt");
    }
}
