package io.github.rakshitsharma0402.dataorbit.formats.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaChange;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaDescriptor;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;

class SchemaCanonTest {

    private static SchemaDescriptor schema(SchemaField... fields) {
        return new SchemaDescriptor(List.of(fields));
    }

    @Test
    void theCanonicalJsonKeepsFieldOrderAndEscapesNames() {
        SchemaDescriptor schema = schema(new SchemaField("b \"q\"", FieldType.STRING, true),
                new SchemaField("a", FieldType.INTEGER, false));
        assertThat(SchemaCanon.canonicalJson(schema)).isEqualTo(
                "{\"fields\":[{\"name\":\"b \\\"q\\\"\",\"type\":\"STRING\",\"nullable\":true},"
                        + "{\"name\":\"a\",\"type\":\"INTEGER\",\"nullable\":false}]}");
    }

    @Test
    void theFingerprintIsStableAndChangesWithAnyAttribute() {
        SchemaDescriptor base = schema(new SchemaField("id", FieldType.INTEGER, false));
        String fingerprint = SchemaCanon.fingerprint(base);
        assertThat(fingerprint).hasSize(64).matches("[0-9a-f]+")
                .isEqualTo(SchemaCanon.fingerprint(schema(new SchemaField("id", FieldType.INTEGER, false))));
        assertThat(SchemaCanon.fingerprint(schema(new SchemaField("id", FieldType.INTEGER, true)))).isNotEqualTo(fingerprint);
        assertThat(SchemaCanon.fingerprint(schema(new SchemaField("id", FieldType.NUMBER, false)))).isNotEqualTo(fingerprint);
        assertThat(SchemaCanon.fingerprint(schema(new SchemaField("ID", FieldType.INTEGER, false)))).isNotEqualTo(fingerprint);
    }

    @Test
    void compareListsAddedRemovedRetypedAndNullabilityByName() {
        SchemaDescriptor from = schema(new SchemaField("id", FieldType.INTEGER, false),
                new SchemaField("gone", FieldType.STRING, true), new SchemaField("amount", FieldType.INTEGER, false));
        SchemaDescriptor to = schema(new SchemaField("amount", FieldType.NUMBER, true),
                new SchemaField("id", FieldType.INTEGER, false), new SchemaField("new", FieldType.DATE, false));

        SchemaChange.Summary summary = SchemaCanon.compare(from, to);
        assertThat(summary.added()).containsExactly(new SchemaField("new", FieldType.DATE, false));
        assertThat(summary.removed()).containsExactly(new SchemaField("gone", FieldType.STRING, true));
        assertThat(summary.retyped()).containsExactly(new SchemaChange.Retyped("amount", FieldType.INTEGER, FieldType.NUMBER));
        assertThat(summary.nullability()).containsExactly(new SchemaChange.NullabilityChanged("amount", false, true));
        assertThat(summary.empty()).isFalse();
        assertThat(SchemaCanon.compare(from, from).empty()).isTrue();
    }
}
