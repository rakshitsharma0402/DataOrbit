package io.github.rakshitsharma0402.dataorbit.kernel.api;

/**
 * An explicit permission on a kind of workspace resource and operation (specification 05,
 * section 3). Roles are named sets of permissions; application services check a permission, never a
 * role (book section 6.3).
 */
public enum Permission {
    WORKSPACE_READ("workspace.read"),
    ASSET_READ("asset.read"),
    PIPELINE_READ("pipeline.read"),
    JOB_READ("job.read"),
    LINEAGE_READ("lineage.read"),
    QUALITY_READ("quality.read"),
    ASSET_WRITE("asset.write"),
    INGESTION_CREATE("ingestion.create"),
    PIPELINE_WRITE("pipeline.write"),
    PIPELINE_RUN("pipeline.run"),
    EXPORT_CREATE("export.create"),
    JOB_CANCEL("job.cancel"),
    ASSET_DELETE("asset.delete"),
    JOB_REVIEW("job.review"),
    MEMBERS_MANAGE("members.manage"),
    WORKSPACE_MANAGE("workspace.manage"),
    AUDIT_READ("audit.read");

    private final String code;

    Permission(String code) {
        this.code = code;
    }

    /** The permission's name as the API and the OpenAPI document show it, for example {@code asset.read}. */
    public String code() {
        return code;
    }
}
