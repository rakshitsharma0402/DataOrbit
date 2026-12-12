package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.List;
import java.util.Objects;

/**
 * The schema of one file: its fields in file order (specification 02, section 2.3). Registration and
 * comparison of schemas come with #104.
 *
 * @param fields the fields, in the order they first appear
 */
public record SchemaDescriptor(List<SchemaField> fields) {

    public SchemaDescriptor {
        fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
    }
}
