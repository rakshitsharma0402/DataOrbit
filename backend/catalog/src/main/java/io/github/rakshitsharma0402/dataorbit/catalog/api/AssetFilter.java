package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.time.Instant;
import java.util.Objects;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;

/**
 * Metadata search over a workspace's assets (book 5.13, specification 05 section 2.4). Every field
 * except {@code state} is optional; they combine with AND.
 *
 * @param text        matched case-insensitively against name and description, or {@code null}
 * @param tag         an exact tag name, or {@code null}
 * @param type        an asset type, or {@code null}
 * @param owner       an owning account, or {@code null}
 * @param state       live or deleted assets
 * @param createdFrom created at or after, or {@code null}
 * @param createdTo   created before, or {@code null}
 * @param sort        the order of the results
 */
public record AssetFilter(String text, String tag, AssetType type, AccountId owner, AssetState state,
        Instant createdFrom, Instant createdTo, AssetSort sort) {

    public AssetFilter {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(sort, "sort");
    }

    /** Every live asset, most recently updated first. */
    public static AssetFilter live() {
        return new AssetFilter(null, null, null, null, AssetState.ACTIVE, null, null, AssetSort.UPDATED_DESC);
    }
}
