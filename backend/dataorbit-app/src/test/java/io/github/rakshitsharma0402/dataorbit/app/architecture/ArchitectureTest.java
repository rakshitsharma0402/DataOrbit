package io.github.rakshitsharma0402.dataorbit.app.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Configuration;

/**
 * The v2 architecture rules of specification 01, section 6, checked against the compiled classes and
 * migrations of every module on the test class path.
 */
class ArchitectureTest {

    /**
     * V1 classes in {@code dataorbit-app} that are not configuration. They move to their owning
     * modules in the milestones specification 01, section 5 names; no class may be added here.
     */
    private static final Set<String> V1_CLASSES_TO_MOVE = Set.of(
            "InvalidStartupSettingFailureAnalyzer", "JdbcClassificationPolicyRevisions", "JdbcJobCommands",
            "JdbcMaintenanceCommands", "JdbcStatusQueries", "JdbcUploadCommands", "MaintenanceScheduler",
            "OwnershipWatch", "RuntimeOwnership", "RuntimeOwnershipException", "RuntimeOwnershipFailureAnalyzer",
            "api/ApiError", "api/ApiErrorHandler", "api/DatasetController", "api/InvalidRequestException",
            "api/ProcessingController", "api/UnsupportedUploadTypeException", "api/UploadController",
            "api/VersionController");

    private static ModuleBoundaries.Contents contents;

    @BeforeAll
    static void readClassPath() {
        List<Path> classPath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(Path::of)
                .filter(path -> !path.endsWith(Path.of("target", "test-classes")))
                .toList();
        contents = ModuleBoundaries.read(classPath);
    }

    @Test
    void everyV2ModuleIsOnTheClassPath() {
        Set<String> modules = contents.classes().stream()
                .map(compiled -> ModuleBoundaries.moduleOf(compiled.internalName()).orElseThrow())
                .collect(java.util.stream.Collectors.toSet());
        assertThat(modules).containsAll(ModuleBoundaries.LAYERED_MODULES);
    }

    @Test
    void modulesUseOnlyTheApiPackagesOfOtherModules() {
        // The assembly wires implementations together, so it is the one module that may reach them.
        assertThat(ModuleBoundaries.nonApiReferences(contents.classes(), "dataorbit-app"::equals)).isEmpty();
    }

    @Test
    void sqlInEachModuleNamesOnlyItsOwnTables() {
        assertThat(ModuleBoundaries.foreignTablesInClasses(contents.classes())).isEmpty();
    }

    @Test
    void eachModuleMigratesOnlyItsOwnTables() {
        assertThat(ModuleBoundaries.foreignTablesInMigrations(contents.migrations())).isEmpty();
    }

    @Test
    void theAssemblyHoldsOnlyConfiguration() throws ClassNotFoundException {
        String appPackage = ModuleBoundaries.BASE + "app/";
        for (ModuleBoundaries.CompiledClass compiled : contents.classes()) {
            String name = compiled.internalName();
            if (!name.startsWith(appPackage) || name.endsWith("/package-info")) {
                continue;
            }
            String relative = name.substring(appPackage.length());
            String topLevel = relative.contains("$") ? relative.substring(0, relative.indexOf('$')) : relative;
            if (V1_CLASSES_TO_MOVE.contains(topLevel)) {
                continue;
            }
            Class<?> type = Class.forName(topLevel.isEmpty() ? name : (appPackage + topLevel).replace('/', '.'));
            assertThat(type.isAnnotationPresent(Configuration.class) || type.isAnnotationPresent(SpringBootApplication.class))
                    .as("%s must be a @Configuration class: dataorbit-app only assembles", type.getName())
                    .isTrue();
        }
    }
}
