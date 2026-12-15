package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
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
 * (handbook chapters 08 and 24): no public type in the validation package may expose {@link Path}
 * or {@link File} in a method, constructor, record component or field.
 */
class ValidationContractsBoundaryTest {

    private static final String PACKAGE = FileValidator.class.getPackageName();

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

        assertThat(types).contains(FileValidator.class, ValidationRequest.class, ValidationResult.class);
        assertThat(violations).isEmpty();
    }

    @Test
    void theValidatorHasOneOperationThatReportsReadFailuresAsIOException() throws Exception {
        assertThat(FileValidator.class.getDeclaredMethods()).hasSize(1);
        Method validate = FileValidator.class.getMethod("validate", ValidationRequest.class);

        assertThat(validate.getReturnType()).isEqualTo(ValidationResult.class);
        assertThat(validate.getExceptionTypes()).containsExactly(IOException.class);
    }

    private static void check(List<String> violations, Class<?> owner, String where, Type type) {
        String name = type.getTypeName();
        if (name.contains(Path.class.getName()) || name.contains(File.class.getName())) {
            violations.add(owner.getSimpleName() + " " + where + ": " + name);
        }
    }

    private static List<Class<?>> publicTypesInPackage() throws IOException, URISyntaxException, ClassNotFoundException {
        Path root = Path.of(FileValidator.class.getProtectionDomain().getCodeSource().getLocation().toURI());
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
