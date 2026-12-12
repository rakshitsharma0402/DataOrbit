package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.util.List;
import java.util.Objects;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;

/**
 * An asset to register.
 *
 * @param name        1 to 200 characters, unique among live assets of the workspace
 * @param type        what kind of data it holds
 * @param description up to 4,000 characters, or {@code null}
 * @param owner       the owning account, or {@code null}
 * @param tags        tag names: a lowercase letter or digit followed by up to 62 of {@code a-z 0-9 _ . -}
 */
public record NewAsset(String name, AssetType type, String description, AccountId owner, List<String> tags) {

    public NewAsset {
        Objects.requireNonNull(type, "type");
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
}
