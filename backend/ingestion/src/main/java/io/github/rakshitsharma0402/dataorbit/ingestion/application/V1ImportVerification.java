package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskState;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The stored-object check of the V1 data migration (specification 07, section 6). The migration itself
 * runs inside one database transaction and cannot read files, so the first start after it inspects every
 * object a migrated request depends on, before the application serves anything: each must be finalized
 * with exactly the size and SHA-256 its record names, and every pending maintenance task of a migrated
 * request must name an object that exists with its expected SHA-256 (a task V1 was running is already
 * {@code BLOCKED} for review). Only then is the migration marked verified. Any
 * difference stops startup and nothing is changed, so the V1 backup can still be restored; nothing is
 * ever moved, repaired or removed here.
 */
public final class V1ImportVerification {

    private static final Logger LOG = LoggerFactory.getLogger(V1ImportVerification.class);
    private static final int LISTED = 5;

    private final V1ImportRecords records;
    private final CatalogQueries catalog;
    private final TaskCommands tasks;
    private final StorageService storage;
    private final Clock clock;

    public V1ImportVerification(V1ImportRecords records, CatalogQueries catalog, TaskCommands tasks,
            StorageService storage, Clock clock) {
        this.records = Objects.requireNonNull(records, "records");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Verifies once, if a V1 migration is waiting for it.
     *
     * @return the number of objects verified, or empty when there was nothing to verify
     * @throws V1ImportVerificationException if any object differs from its record
     */
    public Optional<Integer> verifyIfPending() {
        if (!records.verificationPending()) {
            return Optional.empty();
        }
        List<V1ImportRecords.MigratedObject> objects = records.objectsToVerify();
        LOG.info("Verifying the {} migrated version and quarantine objects of the V1 data migration, then the "
                + "objects of its pending maintenance tasks", objects.size());
        List<String> problems = new ArrayList<>();
        int differing = 0;
        for (V1ImportRecords.MigratedObject object : objects) {
            String problem = check(object);
            if (problem != null) {
                differing++;
                if (problems.size() < LISTED) {
                    problems.add("request " + object.requestId() + ": " + problem);
                }
            }
        }
        int checked = objects.size();
        for (java.util.UUID request : records.migratedRequestIds()) {
            for (TaskType type : List.of(TaskType.STAGING_CLEANUP, TaskType.QUARANTINE_EXPIRY)) {
                Optional<MaintenanceTask> task = tasks.latest(request, type);
                if (task.isEmpty() || !pending(task.get().state())) {
                    continue;
                }
                checked++;
                String problem = inspect(new StorageReference(task.get().targetProvider(), task.get().targetKey()),
                        null, task.get().expectedSha256());
                if (problem != null) {
                    differing++;
                    if (problems.size() < LISTED) {
                        problems.add("task " + task.get().taskId() + ": " + problem);
                    }
                }
            }
        }
        if (differing > 0) {
            throw new V1ImportVerificationException(differing, checked, problems);
        }
        records.markVerified(checked, clock.instant());
        LOG.info("The {} stored objects of the V1 data migration ({} migrated, {} of pending tasks) match their records",
                checked, objects.size(), checked - objects.size());
        return Optional.of(checked);
    }

    private static boolean pending(TaskState state) {
        return state == TaskState.PENDING || state == TaskState.RETRY_PENDING;
    }

    private String check(V1ImportRecords.MigratedObject object) {
        StorageReference reference = object.reference();
        Long size = object.sizeBytes();
        String sha256 = object.sha256();
        if (object.versionId() != null) {
            WorkspaceContext system = WorkspaceContext.system(object.workspaceId(), CorrelationId.random());
            Optional<VersionView> version = catalog.findVersion(system, object.versionId());
            if (version.isEmpty()) {
                return "its version is not in the catalog";
            }
            reference = version.get().reference();
            size = version.get().sizeBytes();
            sha256 = version.get().sha256();
        }
        return inspect(reference, size, sha256);
    }

    /** Null when the object is finalized with the SHA-256 (and, if given, the size) of its record. */
    private String inspect(StorageReference reference, Long size, String sha256) {
        ObjectEvidence evidence;
        try {
            evidence = storage.inspectObject(new ObjectInspectionRequest(reference));
        } catch (IOException | RuntimeException e) {
            return "its object could not be inspected (" + e.getClass().getSimpleName() + ")";
        }
        if (evidence.condition() != ObjectCondition.FINALIZED) {
            return "its object is " + evidence.condition();
        }
        if ((size != null && !evidence.observedSizeBytes().equals(size))
                || !evidence.observedSha256().equalsIgnoreCase(sha256)) {
            return "its object's size or SHA-256 differs from the record";
        }
        return null;
    }
}
