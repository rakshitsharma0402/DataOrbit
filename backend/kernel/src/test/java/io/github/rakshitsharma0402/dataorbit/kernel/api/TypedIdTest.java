package io.github.rakshitsharma0402.dataorbit.kernel.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TypedIdTest {

    @Test
    void identifiersOfDifferentKindsAreNeverEqualEvenWithTheSameUuid() {
        UUID uuid = UUID.randomUUID();
        assertThat((Object) new WorkspaceId(uuid)).isNotEqualTo(new AccountId(uuid));
        assertThat(new WorkspaceId(uuid)).isEqualTo(new WorkspaceId(uuid));
    }

    @Test
    void parseAcceptsOnlyTheCanonicalUuidForm() {
        UUID uuid = UUID.randomUUID();
        assertThat(AssetId.parse(uuid.toString()).value()).isEqualTo(uuid);
        assertThat(AssetId.parse(uuid.toString().toUpperCase()).value()).isEqualTo(uuid);
        assertThatThrownBy(() -> AssetId.parse("1-1-1-1-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AssetId.parse("not-a-uuid")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AssetId.parse(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aNullValueIsRejected() {
        assertThatThrownBy(() -> new JobId(null)).isInstanceOf(NullPointerException.class);
    }

    /** Compiles a snippet that passes an AccountId where a WorkspaceId is expected: it must not compile. */
    @Test
    void identifiersCannotBeMixedUpAtCompileTime(@TempDir Path out) throws IOException {
        String mixedUp = """
                import io.github.rakshitsharma0402.dataorbit.kernel.api.*;
                class MixedUp {
                    static void needsWorkspace(WorkspaceId id) { }
                    static void call() { needsWorkspace(AccountId.random()); }
                }
                """;
        String correct = mixedUp.replace("AccountId.random()", "WorkspaceId.random()");

        assertThat(compiles("MixedUp", mixedUp, out)).as("AccountId given for a WorkspaceId").isFalse();
        assertThat(compiles("MixedUp", correct, out)).as("WorkspaceId given for a WorkspaceId").isTrue();
    }

    private static boolean compiles(String className, String source, Path out) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        JavaFileObject file = new SimpleJavaFileObject(
                URI.create("string:///" + className + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return source;
            }
        };
        Path classes = Files.createDirectories(out.resolve(UUID.randomUUID().toString()));
        List<String> options = List.of("-classpath", System.getProperty("java.class.path"), "-d", classes.toString());
        return compiler.getTask(null, null, new DiagnosticCollector<>(), options, null, List.of(file)).call();
    }
}
