package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadConflictException;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;

/** The upload commands against real PostgreSQL, on a migrated temporary schema, with a fixed clock. */
class JdbcUploadCommandsTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00.123456Z");
    private static final ApplicationRunId RUN = ApplicationRunId.random();
    private static final String SHA = "0f".repeat(32);

    private TemporarySchema schema;
    private DataSource dataSource;
    private JdbcClient jdbc;
    private JdbcUploadCommands commands;

    @BeforeEach
    void migrate() throws SQLException {
        schema = TemporarySchema.create();
        schema.migrate();
        dataSource = schema.dataSource();
        jdbc = JdbcClient.create(dataSource);
        commands = commands();
    }

    @AfterEach
    void drop() throws SQLException {
        schema.close();
    }

    @Test
    void initializeCreatesTheDatasetAndItsEvent() {
        UUID id = initialized();

        DatasetUpload upload = commands.find(id).orElseThrow();
        assertThat(upload.state()).isEqualTo(UploadState.INITIALIZED);
        assertThat(upload.originalFilename()).isEqualTo("sales.csv");
        assertThat(upload.declaredSizeBytes()).isEqualTo(1_234);
        assertThat(upload.attemptId()).isNull();
        assertThat(upload.owner()).isNull();
        assertThat(upload.staged()).isNull();
        assertThat(upload.createdAt()).isEqualTo(NOW).isEqualTo(upload.updatedAt());
        assertThat(events(id)).containsExactly("DATASET_INITIALIZED {\"declaredSizeBytes\": 1234}");
    }

    @Test
    void aClaimRecordsTheAttemptAndOwner() {
        UUID id = initialized();
        UploadClaim claim = claimFor(id);

        commands.claim(claim);

        DatasetUpload upload = commands.find(id).orElseThrow();
        assertThat(upload.state()).isEqualTo(UploadState.UPLOADING);
        assertThat(upload.attemptId()).isEqualTo(claim.attemptId());
        assertThat(upload.owner()).isEqualTo(RUN);
        assertThat(events(id)).last().asString()
                .isEqualTo("UPLOAD_CLAIMED {\"attemptId\": \"" + claim.attemptId() + "\", \"ownerRunId\": \"" + RUN + "\"}");
    }

    @Test
    void upl01_concurrentClaimsForOneDatasetLetExactlyOneWin() throws Exception {
        UUID id = initialized();
        int contenders = 16;
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(contenders);
        List<UploadClaim> claims = new ArrayList<>();
        List<Future<Boolean>> outcomes = new ArrayList<>();
        try {
            for (int i = 0; i < contenders; i++) {
                UploadClaim claim = new UploadClaim(id, UUID.randomUUID(), ApplicationRunId.random());
                JdbcUploadCommands own = commands();
                claims.add(claim);
                outcomes.add(pool.submit(() -> {
                    go.await();
                    try {
                        own.claim(claim);
                        return true;
                    } catch (UploadConflictException conflict) {
                        return false;
                    }
                }));
            }
            go.countDown();
            List<UploadClaim> winners = new ArrayList<>();
            for (int i = 0; i < contenders; i++) {
                if (outcomes.get(i).get(30, TimeUnit.SECONDS)) {
                    winners.add(claims.get(i));
                }
            }

            assertThat(winners).hasSize(1);
            DatasetUpload upload = commands.find(id).orElseThrow();
            assertThat(upload.attemptId()).isEqualTo(winners.getFirst().attemptId());
            assertThat(upload.owner()).isEqualTo(winners.getFirst().owner());
            assertThat(events(id)).filteredOn(e -> e.startsWith("UPLOAD_CLAIMED")).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void commitStagedRecordsTheVerifiedFacts() {
        UUID id = initialized();
        UploadClaim claim = claimFor(id);
        commands.claim(claim);

        commands.commitStaged(claim, staged(id, claim));

        DatasetUpload upload = commands.find(id).orElseThrow();
        assertThat(upload.state()).isEqualTo(UploadState.STAGED);
        assertThat(upload.staged()).isEqualTo(staged(id, claim));
        assertThat(upload.attemptId()).isEqualTo(claim.attemptId());
        assertThat(events(id)).last().asString().isEqualTo("UPLOAD_STAGED {\"sha256\": \"" + SHA
                + "\", \"attemptId\": \"" + claim.attemptId() + "\", \"sizeBytes\": 1200}");
    }

    @Test
    void upl02_aStaleAttemptOrAnotherRunChangesNothing() {
        UUID id = initialized();
        UploadClaim claim = claimFor(id);
        commands.claim(claim);
        UploadClaim staleAttempt = new UploadClaim(id, UUID.randomUUID(), RUN);
        UploadClaim otherRun = new UploadClaim(id, claim.attemptId(), ApplicationRunId.random());
        DatasetUpload before = commands.find(id).orElseThrow();
        List<String> eventsBefore = events(id);

        for (UploadClaim stale : List.of(staleAttempt, otherRun)) {
            assertConflict(() -> commands.commitStaged(stale, staged(id, stale)));
            assertConflict(() -> commands.release(stale));
            assertConflict(() -> commands.markRecoveryRequired(stale));
        }

        assertThat(commands.find(id)).contains(before);
        assertThat(events(id)).isEqualTo(eventsBefore);
    }

    @Test
    void upl02_aCompletedAttemptCannotCommitTwiceOrBeReleased() {
        UUID id = initialized();
        UploadClaim claim = claimFor(id);
        commands.claim(claim);
        commands.commitStaged(claim, staged(id, claim));

        assertConflict(() -> commands.commitStaged(claim, staged(id, claim)));
        assertConflict(() -> commands.release(claim));
        assertConflict(() -> commands.markRecoveryRequired(claim));
        assertConflict(() -> commands.claim(claimFor(id)));
        assertThat(commands.find(id).orElseThrow().state()).isEqualTo(UploadState.STAGED);
    }

    @Test
    void releaseFreesTheDatasetForAFreshAttempt() {
        UUID id = initialized();
        UploadClaim first = claimFor(id);
        commands.claim(first);

        commands.release(first);

        DatasetUpload upload = commands.find(id).orElseThrow();
        assertThat(upload.state()).isEqualTo(UploadState.INITIALIZED);
        assertThat(upload.attemptId()).isNull();
        assertThat(upload.owner()).isNull();
        UploadClaim second = claimFor(id);
        commands.claim(second);
        assertThat(commands.find(id).orElseThrow().attemptId()).isEqualTo(second.attemptId());
        assertConflict(() -> commands.commitStaged(first, staged(id, first)));
    }

    @Test
    void recoveryRequiredKeepsTheAttemptAndBlocksEverything() {
        UUID id = initialized();
        UploadClaim claim = claimFor(id);
        commands.claim(claim);

        commands.markRecoveryRequired(claim);

        DatasetUpload upload = commands.find(id).orElseThrow();
        assertThat(upload.state()).isEqualTo(UploadState.RECOVERY_REQUIRED);
        assertThat(upload.attemptId()).isEqualTo(claim.attemptId());
        assertConflict(() -> commands.claim(claimFor(id)));
        assertConflict(() -> commands.commitStaged(claim, staged(id, claim)));
        assertConflict(() -> commands.release(claim));
        assertThat(events(id)).last().asString()
                .isEqualTo("UPLOAD_RECOVERY_REQUIRED {\"attemptId\": \"" + claim.attemptId() + "\"}");
    }

    @Test
    void anUnknownDatasetIsNotFound() {
        UUID unknown = UUID.randomUUID();
        UploadClaim claim = claimFor(unknown);

        assertThat(commands.find(unknown)).isEmpty();
        assertThatThrownBy(() -> commands.claim(claim)).isInstanceOf(DatasetNotFoundException.class);
        assertThatThrownBy(() -> commands.commitStaged(claim, staged(unknown, claim)))
                .isInstanceOf(DatasetNotFoundException.class);
        assertThatThrownBy(() -> commands.release(claim)).isInstanceOf(DatasetNotFoundException.class);
        assertThatThrownBy(() -> commands.markRecoveryRequired(claim)).isInstanceOf(DatasetNotFoundException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM processing_events").query(Long.class).single()).isZero();
    }

    @Test
    void theStateChangeAndItsEventCommitTogetherOrNotAtAll() {
        UUID id = initialized();
        jdbc.sql("""
                CREATE FUNCTION fail_claim_events() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.event_type = 'UPLOAD_CLAIMED' THEN RAISE EXCEPTION 'injected event failure'; END IF;
                    RETURN NEW;
                END $$""").update();
        jdbc.sql("CREATE TRIGGER fail_claim_events BEFORE INSERT ON processing_events"
                + " FOR EACH ROW EXECUTE FUNCTION fail_claim_events()").update();

        assertThatThrownBy(() -> commands.claim(claimFor(id))).isInstanceOf(DataAccessException.class);

        DatasetUpload upload = commands.find(id).orElseThrow();
        assertThat(upload.state()).isEqualTo(UploadState.INITIALIZED);
        assertThat(upload.attemptId()).isNull();
        assertThat(events(id)).containsExactly("DATASET_INITIALIZED {\"declaredSizeBytes\": 1234}");
    }

    private JdbcUploadCommands commands() {
        return new JdbcUploadCommands(JdbcClient.create(dataSource),
                new TransactionTemplate(new DataSourceTransactionManager(dataSource)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private UUID initialized() {
        UUID id = UUID.randomUUID();
        commands.createInitialized(new NewDataset(id, "sales.csv", 1_234));
        return id;
    }

    private static UploadClaim claimFor(UUID datasetId) {
        return new UploadClaim(datasetId, UUID.randomUUID(), RUN);
    }

    private static StagedUpload staged(UUID datasetId, UploadClaim claim) {
        return new StagedUpload(new ObjectLocation("local", "staging/" + datasetId + "/" + claim.attemptId() + ".csv"),
                "sales.csv", 1_200, SHA);
    }

    private List<String> events(UUID datasetId) {
        return jdbc.sql("SELECT event_type || ' ' || payload::text FROM processing_events"
                        + " WHERE dataset_id = :id AND job_id IS NULL ORDER BY event_sequence")
                .param("id", datasetId)
                .query(String.class)
                .list();
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(UploadConflictException.class);
    }
}
