package io.github.rakshitsharma0402.dataorbit.storage.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Guards the rule that business contracts use {@link StorageReference}, never a filesystem path
 * (handbook chapters 10 and 24): no public type in this package may expose {@link Path} or {@link
 * File} in a method, constructor, record component or field.
 */
class StorageApiBoundaryTest {

    private static final String PACKAGE = StorageReference.class.getPackageName();

    @Test
    void noPublicContractExposesAFilesystemPath() throws Exception {
        List<String> violations = new ArrayList<>();
        List<Class<?>> types = publicTypesInPackage();

        for (Class<?> type : types) {
            for (RecordComponent component : type.isRecord() ? type.getRecordComponents() : new RecordComponent[0]) {
                check(violations, type, "component " + component.getName(), component.getGenericType());
            }
            for (Method method : type.getMethods()) {
                if (method.getDeclaringClass() != type) {
                    continue;
                }
                check(violations, type, method.getName() + " return", method.getGenericReturnType());
                for (Type parameter : method.getGenericParameterTypes()) {
                    check(violations, type, method.getName() + " parameter", parameter);
                }
            }
            for (var constructor : type.getConstructors()) {
                for (Type parameter : constructor.getGenericParameterTypes()) {
                    check(violations, type, "constructor parameter", parameter);
                }
            }
            for (var field : type.getFields()) {
                check(violations, type, "field " + field.getName(), field.getGenericType());
            }
        }

        assertThat(types).contains(
                StorageService.class, StorageReference.class, StagingRequest.class, ObjectWriteRequest.class,
                AssetVersionObject.class, JobArtifactObject.class, IngestionUploadObject.class, VerifiedRemovalRequest.class);
        assertThat(violations).isEmpty();
    }

    @Test
    void theServiceOffersExactlyTheTenApprovedOperations() {
        // The seven V1 operations (handbook chapters 10 and 27) and the three of ADR-0018. Changing this
        // list is an architecture change and needs a new ADR first.
        assertThat(Stream.of(StorageService.class.getDeclaredMethods()).map(Method::getName))
                .containsExactlyInAnyOrder(
                        "stage", "open", "transfer", "quarantine", "cleanupStaging", "removeQuarantinedObject", "inspect",
                        "write", "remove", "inspectObject");
    }

    private static void check(List<String> violations, Class<?> owner, String where, Type type) {
        String name = type.getTypeName();
        if (name.contains(Path.class.getName()) || name.contains(File.class.getName())) {
            violations.add(owner.getSimpleName() + " " + where + ": " + name);
        }
    }

    private static List<Class<?>> publicTypesInPackage() throws IOException, URISyntaxException, ClassNotFoundException {
        Path root = Path.of(StorageReference.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path packageDir = root.resolve(PACKAGE.replace('.', '/'));
        List<Class<?>> types = new ArrayList<>();
        try (Stream<Path> files = Files.list(packageDir)) {
            for (Path file : files.toList()) {
                String fileName = file.getFileName().toString();
                if (!fileName.endsWith(".class") || fileName.contains("$") || fileName.equals("package-info.class")) {
                    continue;
                }
                Class<?> type = Class.forName(PACKAGE + "." + fileName.substring(0, fileName.length() - ".class".length()));
                if (Modifier.isPublic(type.getModifiers())) {
                    types.add(type);
                }
            }
        }
        return types;
    }
}
