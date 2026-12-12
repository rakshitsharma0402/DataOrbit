package io.github.rakshitsharma0402.dataorbit.catalog.api;

/** The orders a search may ask for. Every order ends with the asset ID, so pages are stable. */
public enum AssetSort {
    NAME_ASC,
    NAME_DESC,
    CREATED_ASC,
    CREATED_DESC,
    UPDATED_ASC,
    UPDATED_DESC
}
