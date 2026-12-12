package io.github.rakshitsharma0402.dataorbit.app.architecture;

import static java.lang.classfile.ClassFile.ACC_PUBLIC;
import static java.lang.classfile.ClassFile.ACC_STATIC;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Proves that the architecture rules catch what they are meant to: each test builds a class that
 * breaks one rule, with the JDK class-file API, and checks that the rule reports it.
 */
class ModuleBoundariesTest {

    private static final String PKG = "io.github.rakshitsharma0402.dataorbit.";

    @Test
    void aReferenceToAnotherModulesNonApiClassFails() {
        ModuleBoundaries.CompiledClass offending = classWithField(
                PKG + "catalog.application.Offender", PKG + "identity.domain.Account");

        assertThat(ModuleBoundaries.nonApiReferences(List.of(offending), module -> false))
                .singleElement().asString()
                .contains("catalog.application.Offender", "identity.domain.Account", "not in the api package");
    }

    @Test
    void aReferenceInAMethodSignatureOrCallFails() {
        ModuleBoundaries.CompiledClass offending = classCalling(
                PKG + "web.application.Caller", PKG + "identity.infrastructure.JdbcAccounts", null);

        assertThat(ModuleBoundaries.nonApiReferences(List.of(offending), module -> false)).hasSize(1);
    }

    @Test
    void referencesToApiPackagesAndToTheSameModuleAreAllowed() {
        List<ModuleBoundaries.CompiledClass> classes = List.of(
                classWithField(PKG + "catalog.application.A", PKG + "kernel.api.WorkspaceId"),
                classWithField(PKG + "catalog.application.B", PKG + "catalog.domain.Asset"),
                classWithField(PKG + "catalog.application.C", PKG + "storage.api.StorageReference"));

        assertThat(ModuleBoundaries.nonApiReferences(classes, module -> false)).isEmpty();
    }

    @Test
    void anExemptReferrerIsNotChecked() {
        ModuleBoundaries.CompiledClass assembly = classWithField(
                PKG + "app.IdentityConfiguration", PKG + "identity.infrastructure.JdbcAccounts");

        assertThat(ModuleBoundaries.nonApiReferences(List.of(assembly), "dataorbit-app"::equals)).isEmpty();
    }

    @Test
    void sqlNamingAnotherDomainsTableFails() {
        ModuleBoundaries.CompiledClass offending = classCalling(
                PKG + "catalog.infrastructure.JdbcAssets", null,
                "SELECT a.asset_id FROM catalog_assets a JOIN identity_memberships m ON m.workspace_id = a.workspace_id");

        assertThat(ModuleBoundaries.foreignTablesInClasses(List.of(offending)))
                .singleElement().asString().contains("identity_memberships");
    }

    @Test
    void sqlNamingOwnTablesPassesAndPlainTextIsIgnored() {
        List<ModuleBoundaries.CompiledClass> classes = List.of(
                classCalling(PKG + "identity.infrastructure.A", null,
                        "UPDATE identity_sessions SET revoked_at = :now WHERE attempted_at > :from ORDER BY x"),
                classCalling(PKG + "identity.infrastructure.B", null, "Copied from the source into the table"),
                classCalling(PKG + "kernel.infrastructure.C", null, "INSERT INTO platform_outbox (event_id) VALUES (?)"),
                classCalling(PKG + "kernel.infrastructure.D", null,
                        "INSERT INTO platform_idempotency_keys (k) VALUES (?) ON CONFLICT (k) DO UPDATE SET k = EXCLUDED.k"));

        assertThat(ModuleBoundaries.foreignTablesInClasses(classes)).isEmpty();
    }

    @Test
    void aTableFunctionCallIsNotATable() {
        assertThat(ModuleBoundaries.tablesIn("SELECT count(*) FROM read_parquet ('x') AS t JOIN catalog_assets a ON true"))
                .containsExactly("catalog_assets");
    }

    @Test
    void theWebModuleMayNotHoldSql() {
        ModuleBoundaries.CompiledClass offending = classCalling(
                PKG + "web.application.Shortcut", null, "SELECT * FROM identity_accounts");

        assertThat(ModuleBoundaries.foreignTablesInClasses(List.of(offending))).hasSize(1);
    }

    @Test
    void aMigrationChangingAnotherDomainsTableFails() {
        List<ModuleBoundaries.Migration> migrations = List.of(
                new ModuleBoundaries.Migration("db/migration/identity/V4__identity.sql", """
                        CREATE TABLE identity_accounts (account_id UUID PRIMARY KEY);
                        -- CREATE TABLE catalog_assets is only a comment
                        CREATE INDEX identity_accounts_x ON identity_accounts (account_id);
                        CREATE TRIGGER identity_accounts_guard BEFORE UPDATE OR DELETE ON identity_accounts
                            FOR EACH ROW EXECUTE FUNCTION reject_history_change();
                        """),
                new ModuleBoundaries.Migration("db/migration/catalog/V9__bad.sql", """
                        CREATE TABLE catalog_assets (workspace_id UUID REFERENCES identity_workspaces);
                        ALTER TABLE identity_accounts ADD COLUMN x TEXT;
                        """),
                new ModuleBoundaries.Migration("db/migration/V1__baseline.sql", "CREATE TABLE datasets (id UUID);"));

        assertThat(ModuleBoundaries.foreignTablesInMigrations(migrations))
                .singleElement().asString().contains("V9__bad.sql", "identity_accounts");
    }

    @Test
    void modulesAreDerivedFromPackages() {
        assertThat(ModuleBoundaries.moduleOf(ModuleBoundaries.BASE + "storage/api/StorageReference")).contains("storage-api");
        assertThat(ModuleBoundaries.moduleOf(ModuleBoundaries.BASE + "storage/local/X")).contains("storage-local");
        assertThat(ModuleBoundaries.moduleOf(ModuleBoundaries.BASE + "app/X")).contains("dataorbit-app");
        assertThat(ModuleBoundaries.moduleOf("java/lang/String")).isEmpty();
    }

    private static ModuleBoundaries.CompiledClass classWithField(String className, String fieldType) {
        byte[] bytes = ClassFile.of().build(ClassDesc.of(className),
                builder -> builder.withField("field", ClassDesc.of(fieldType), ACC_PUBLIC));
        return new ModuleBoundaries.CompiledClass(className.replace('.', '/'), bytes);
    }

    /** A class with one static method that calls {@code target.run()} and/or loads a string constant. */
    private static ModuleBoundaries.CompiledClass classCalling(String className, String target, String constant) {
        byte[] bytes = ClassFile.of().build(ClassDesc.of(className), builder -> builder.withMethodBody(
                "run", MethodTypeDesc.of(ConstantDescs.CD_void), ACC_PUBLIC | ACC_STATIC, code -> {
                    if (target != null) {
                        code.invokestatic(ClassDesc.of(target), "run", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    if (constant != null) {
                        code.ldc(constant);
                        code.pop();
                    }
                    code.return_();
                }));
        return new ModuleBoundaries.CompiledClass(className.replace('.', '/'), bytes);
    }
}
