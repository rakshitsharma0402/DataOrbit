package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.util.List;
import java.util.Optional;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;

/**
 * A partial update of an asset's metadata (JSON Merge Patch semantics, specification 05). A
 * {@code null} field is left unchanged; an empty {@link Optional} clears an optional field.
 *
 * @param name        the new name, or {@code null}
 * @param description the new description, empty to clear it, or {@code null}
 * @param owner       the new owner, empty to clear it, or {@code null}
 * @param tags        the complete new set of tags, or {@code null}
 */
public record AssetChange(String name, Optional<String> description, Optional<AccountId> owner, List<String> tags) {

    public AssetChange {
        tags = tags == null ? null : List.copyOf(tags);
    }

    /** Whether nothing would change. */
    public boolean isEmpty() {
        return name == null && description == null && owner == null && tags == null;
    }
}
