package io.github.rakshitsharma0402.dataorbit.formats.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class SchemaBuilderTest {

    // The regular expressions the scanners replace; the scanners must agree with them exactly.
    private static final Pattern INTEGER = Pattern.compile("[+-]?\\d+");
    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+\\.\\d*|\\.\\d+|\\d+)([eE][+-]?\\d+)?");
    private static final Pattern DATE = Pattern.compile("\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])");

    @Test
    void scannersAgreeWithTheRegularExpressions() {
        List<String> samples = new ArrayList<>(List.of("", "0", "+", "-", ".", "5.", ".5", "-.5", "+1e5", "1e", "1e+",
                "1E-07", "1.2.3", "007", "12a", "٣", "1 ", " 1", "2026-12-13", "2026-13-01", "2026-00-10", "2026-12-32",
                "2026-12-30", "2026-02-31", "202-12-13", "2026/12/13", "2026-1-13", "99999-12-13", "2026-12-13T10:00"));
        Random random = new Random(42);
        String alphabet = "0123456789+-.eE: T";
        for (int n = 0; n < 200_000; n++) {
            StringBuilder text = new StringBuilder();
            int length = random.nextInt(12);
            for (int i = 0; i < length; i++) {
                text.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            samples.add(text.toString());
        }
        for (int n = 0; n < 50_000; n++) {
            samples.add(String.format("%04d-%02d-%02d", random.nextInt(10_000), random.nextInt(14), random.nextInt(34)));
        }
        for (String text : samples) {
            assertThat(SchemaBuilder.isInteger(text)).as(text).isEqualTo(INTEGER.matcher(text).matches());
            assertThat(SchemaBuilder.isNumber(text)).as(text).isEqualTo(NUMBER.matcher(text).matches());
            assertThat(text.length() == 10 && SchemaBuilder.isDatePrefix(text)).as(text).isEqualTo(DATE.matcher(text).matches());
        }
    }

    @Test
    void typesTextValuesAndStopsTypingAStringField() {
        assertThat(SchemaBuilder.typeOfText("12")).isEqualTo(FieldType.INTEGER);
        assertThat(SchemaBuilder.typeOfText("-1.5e3")).isEqualTo(FieldType.NUMBER);
        assertThat(SchemaBuilder.typeOfText("2026-12-13")).isEqualTo(FieldType.DATE);
        assertThat(SchemaBuilder.typeOfText("2026-12-13 10:00:00.5+01:00")).isEqualTo(FieldType.TIMESTAMP);
        assertThat(SchemaBuilder.typeOfText("2026-12-13X")).isEqualTo(FieldType.STRING);
        assertThat(SchemaBuilder.typeOfText("TRUE")).isEqualTo(FieldType.BOOLEAN);

        SchemaBuilder schema = new SchemaBuilder();
        schema.field("a");
        schema.field("b");
        schema.textValue("a", "1");
        schema.textValue("b", "x");
        schema.endRecord(Set.of("a", "b"));
        schema.textValue("a", "2.5");
        schema.textValue("b", "");
        schema.textValue("b", "3");
        schema.endRecord(Set.of("a", "b"));
        assertThat(schema.build().fields()).extracting(f -> f.name() + ":" + f.type() + ":" + f.nullable())
                .containsExactly("a:NUMBER:false", "b:STRING:true");
    }
}
