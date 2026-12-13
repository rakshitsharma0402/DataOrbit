package io.github.rakshitsharma0402.dataorbit.app.architecture;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reads compiled DataOrbit classes and migrations and reports violations of the v2 module boundaries
 * (specification 01, section 6; specification 02, section 1.1). Uses the JDK class-file API only.
 *
 * <ul>
 *   <li>Only {@code api} packages of a v2 module may be referenced from another module.</li>
 *   <li>SQL in a v2 module names only tables with that module's prefix.</li>
 * </ul>
 */
final class ModuleBoundaries {

    static final String BASE = "io/github/rakshitsharma0402/dataorbit/";

    /** The v2 modules with the api/application/domain/infrastructure layout. */
    static final Set<String> LAYERED_MODULES = Set.of(
            "kernel", "identity", "execution", "catalog", "formats", "quality", "extensions", "lineage",
            "governance", "observability", "processing", "ingestion", "pipelines", "delivery", "web");

    /** Table prefix per v2 module (specification 02, section 1.1); empty for modules without tables. */
    static final Map<String, Optional<String>> TABLE_PREFIXES = Map.ofEntries(
            Map.entry("kernel", Optional.of("platform_")),
            Map.entry("identity", Optional.of("identity_")),
            Map.entry("execution", Optional.of("execution_")),
            Map.entry("catalog", Optional.of("catalog_")),
            Map.entry("formats", Optional.of("formats_")),
            Map.entry("quality", Optional.of("quality_")),
            Map.entry("lineage", Optional.of("lineage_")),
            Map.entry("ingestion", Optional.of("ingestion_")),
            Map.entry("governance", Optional.of("governance_")),
            Map.entry("observability", Optional.of("observability_")),
            Map.entry("pipelines", Optional.of("pipelines_")),
            Map.entry("delivery", Optional.of("delivery_")),
            Map.entry("extensions", Optional.empty()),
            Map.entry("processing", Optional.empty()),
            Map.entry("web", Optional.empty()));

    private static final Pattern TYPE_IN_DESCRIPTOR = Pattern.compile("L(" + Pattern.quote(BASE) + "[^;<]+)[;<]");
    private static final Pattern SQL_STATEMENT =
            Pattern.compile("^\\s*(SELECT|INSERT|UPDATE|DELETE|WITH|CREATE|ALTER|DROP|TRUNCATE|MERGE)\\b",
                    Pattern.CASE_INSENSITIVE);
    // "ON CONFLICT ... DO UPDATE SET" updates the INSERT's own table, so "DO UPDATE" names no table;
    // the row locks "FOR UPDATE" and "FOR NO KEY UPDATE" name none either.
    private static final Pattern TABLE_REFERENCE = Pattern.compile(
            "(?<![:\\w])(?:FROM|JOIN|INTO|(?<!DO\\s)(?<!FOR\\s)(?<!KEY\\s)UPDATE|TABLE|TRUNCATE)\\s+(?:IF\\s+(?:NOT\\s+)?EXISTS\\s+|ONLY\\s+)?([A-Za-z_][A-Za-z0-9_]*)",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> NOT_TABLES = Set.of("if", "only", "select", "lateral", "unnest");
    private static final Set<String> TRIGGER_EVENT_WORDS = Set.of("on", "or", "of");

    private ModuleBoundaries() {
    }

    /** A compiled class: its internal name and bytes. */
    record CompiledClass(String internalName, byte[] bytes) {
    }

    /** A SQL migration: its resource path and text. */
    record Migration(String resource, String sql) {
    }

    /** The module a class or resource belongs to, from its package, or empty if it is not DataOrbit's. */
    static Optional<String> moduleOf(String internalName) {
        if (!internalName.startsWith(BASE)) {
            return Optional.empty();
        }
        String[] parts = internalName.substring(BASE.length()).split("/");
        if (parts.length < 2) {
            return Optional.empty();
        }
        return switch (parts[0]) {
            case "app" -> Optional.of("dataorbit-app");
            case "storage" -> Optional.of("storage-" + parts[1]);
            default -> Optional.of(parts[0]);
        };
    }

    /** Every DataOrbit type that a class references: in its constant pool, descriptors and signatures. */
    static Set<String> referencedTypes(ClassModel model) {
        Set<String> types = new TreeSet<>();
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof ClassEntry classEntry) {
                String name = classEntry.asInternalName();
                while (name.startsWith("[")) {
                    name = name.substring(1);
                }
                if (name.startsWith("L") && name.endsWith(";")) {
                    name = name.substring(1, name.length() - 1);
                }
                if (name.startsWith(BASE)) {
                    types.add(name);
                }
            } else if (entry instanceof Utf8Entry utf8) {
                Matcher matcher = TYPE_IN_DESCRIPTOR.matcher(utf8.stringValue());
                while (matcher.find()) {
                    types.add(matcher.group(1));
                }
            }
        }
        return types;
    }

    /** Cross-module references to anything outside another v2 module's {@code api} package. */
    static List<String> nonApiReferences(List<CompiledClass> classes, Predicate<String> referrerExempt) {
        List<String> violations = new ArrayList<>();
        for (CompiledClass compiled : classes) {
            Optional<String> from = moduleOf(compiled.internalName());
            if (from.isEmpty() || referrerExempt.test(from.get())) {
                continue;
            }
            ClassModel model = ClassFile.of().parse(compiled.bytes());
            for (String target : referencedTypes(model)) {
                Optional<String> to = moduleOf(target);
                if (to.isEmpty() || to.equals(from) || !LAYERED_MODULES.contains(to.get())) {
                    continue;
                }
                String apiPackage = BASE + to.get() + "/api/";
                if (!target.startsWith(apiPackage)) {
                    violations.add(dotted(compiled.internalName()) + " (" + from.get() + ") uses "
                            + dotted(target) + ", which is not in the api package of " + to.get());
                }
            }
        }
        return violations;
    }

    /** SQL in v2 module classes that names a table without the module's prefix. */
    static List<String> foreignTablesInClasses(List<CompiledClass> classes) {
        List<String> violations = new ArrayList<>();
        for (CompiledClass compiled : classes) {
            Optional<String> module = moduleOf(compiled.internalName());
            if (module.isEmpty() || !TABLE_PREFIXES.containsKey(module.get())) {
                continue;
            }
            ClassModel model = ClassFile.of().parse(compiled.bytes());
            for (PoolEntry entry : model.constantPool()) {
                if (entry instanceof StringEntry string && SQL_STATEMENT.matcher(string.stringValue()).find()) {
                    for (String table : tablesIn(string.stringValue())) {
                        if (!ownedBy(module.get(), table)) {
                            violations.add(dotted(compiled.internalName()) + " (" + module.get()
                                    + ") names table " + table + " in SQL");
                        }
                    }
                }
            }
        }
        return violations;
    }

    /** Migrations under {@code db/migration/<module>/} that create or change another module's tables. */
    static List<String> foreignTablesInMigrations(List<Migration> migrations) {
        List<String> violations = new ArrayList<>();
        Pattern definition = Pattern.compile(
                "\\b(?:CREATE\\s+(?:UNIQUE\\s+)?INDEX\\s+\\S+\\s+ON|CREATE\\s+TABLE|ALTER\\s+TABLE|INSERT\\s+INTO|UPDATE|DELETE\\s+FROM)"
                        + "\\s+(?:IF\\s+(?:NOT\\s+)?EXISTS\\s+|ONLY\\s+)?([A-Za-z_][A-Za-z0-9_]*)",
                Pattern.CASE_INSENSITIVE);
        for (Migration migration : migrations) {
            String[] parts = migration.resource().split("/");
            if (parts.length != 4) {
                continue; // db/migration/V1__x.sql: V1 migrations, owned by the V1 assembly
            }
            String module = parts[2];
            if (!TABLE_PREFIXES.containsKey(module)) {
                violations.add(migration.resource() + " is in a folder that is not a v2 module with tables");
                continue;
            }
            Matcher matcher = definition.matcher(withoutComments(migration.sql()));
            while (matcher.find()) {
                String table = matcher.group(1).toLowerCase(Locale.ROOT);
                // "BEFORE UPDATE ON t" and "UPDATE OR DELETE ON t" in a trigger definition name no table here.
                if (TRIGGER_EVENT_WORDS.contains(table)) {
                    continue;
                }
                if (!ownedBy(module, table)) {
                    violations.add(migration.resource() + " (" + module + ") changes table " + table);
                }
            }
        }
        return violations;
    }

    static Set<String> tablesIn(String sql) {
        Set<String> tables = new TreeSet<>();
        String text = withoutComments(sql);
        Matcher matcher = TABLE_REFERENCE.matcher(text);
        while (matcher.find()) {
            String name = matcher.group(1).toLowerCase(Locale.ROOT);
            // "FROM read_parquet(...)" calls a table function (DuckDB in processing); it names no table.
            boolean functionCall = text.substring(matcher.end()).stripLeading().startsWith("(");
            // PostgreSQL's own catalog ("FROM pg_locks", the runtime ownership check) belongs to no module.
            boolean systemCatalog = name.startsWith("pg_");
            if (!NOT_TABLES.contains(name) && !functionCall && !systemCatalog) {
                tables.add(name);
            }
        }
        return tables;
    }

    private static boolean ownedBy(String module, String table) {
        return TABLE_PREFIXES.get(module).map(table::startsWith).orElse(false);
    }

    private static String withoutComments(String sql) {
        return sql.replaceAll("--[^\\n]*", " ");
    }

    private static String dotted(String internalName) {
        return internalName.replace('/', '.');
    }

    /** Reads the DataOrbit classes and v2 migrations of the given class path entries. */
    static Contents read(List<Path> classPath) {
        Map<String, CompiledClass> classes = new TreeMap<>();
        List<Migration> migrations = new ArrayList<>();
        for (Path entry : classPath) {
            try {
                if (Files.isDirectory(entry)) {
                    readDirectory(entry, classes, migrations);
                } else if (entry.toString().endsWith(".jar") && Files.isRegularFile(entry)) {
                    readJar(entry, classes, migrations);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return new Contents(List.copyOf(classes.values()), migrations);
    }

    /** What {@link #read} found. */
    record Contents(List<CompiledClass> classes, List<Migration> migrations) {
    }

    private static void readDirectory(Path root, Map<String, CompiledClass> classes, List<Migration> migrations)
            throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = root.relativize(file).toString().replace('\\', '/');
                add(name, Files.readAllBytes(file), classes, migrations);
            }
        }
    }

    private static void readJar(Path jar, Map<String, CompiledClass> classes, List<Migration> migrations)
            throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            Enumeration<JarEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory() || !(entry.getName().startsWith(BASE) || entry.getName().startsWith("db/migration/"))) {
                    continue;
                }
                try (InputStream in = file.getInputStream(entry)) {
                    add(entry.getName(), in.readAllBytes(), classes, migrations);
                }
            }
        }
    }

    private static void add(String name, byte[] bytes, Map<String, CompiledClass> classes, List<Migration> migrations) {
        if (name.startsWith(BASE) && name.endsWith(".class") && !name.endsWith("module-info.class")) {
            String internalName = name.substring(0, name.length() - ".class".length());
            classes.putIfAbsent(internalName, new CompiledClass(internalName, bytes));
        } else if (name.startsWith("db/migration/") && name.endsWith(".sql")) {
            migrations.add(new Migration(name, new String(bytes, StandardCharsets.UTF_8)));
        }
    }
}
