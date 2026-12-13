package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The schema the validator uses is the schema of specification 06, byte for byte. */
class DefinitionSchemaTest {

    @Test
    void theBundledSchemaIsTheDocumentedOne() throws IOException {
        Path documented = Path.of("..", "..", "docs", "design", "v2", "pipeline", "pipeline-definition.schema.json");
        try (InputStream bundled = DefinitionSchema.class.getResourceAsStream(DefinitionSchema.RESOURCE)) {
            assertThat(new String(bundled.readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo(Files.readString(documented));
        }
    }

    @Test
    void validatorPointersAreJsonPointers() {
        assertThat(DefinitionSchema.pointer("")).isEmpty();
        assertThat(DefinitionSchema.pointer("/nodes/0/type")).isEqualTo("/nodes/0/type");
        assertThat(DefinitionSchema.pointer("$.nodes[0].type")).isEqualTo("/nodes/0/type");
        assertThat(DefinitionSchema.pointer("$['a/b']")).isEqualTo("/a~1b");
    }
}
