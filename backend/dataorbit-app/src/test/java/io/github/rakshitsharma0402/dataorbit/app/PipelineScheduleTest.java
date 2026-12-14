package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.DurableJobsTest.MutableClock;
import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.execution.application.ScheduleService;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.JdbcScheduleRepository;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineScheduling;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Schedules of pipelines (#116): they follow the active version and are replaced with it, cron slots
 * honour their time zone, a fire after downtime runs once, a fire while a run is active starts nothing
 * and moves on, and a one-time schedule fires once.
 */
class PipelineScheduleTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PEOPLE_CSV = "id,name,status,amount\n1,Ada,active,12.5\n2,Bob,trial,10\n"
            + "3,Cy,closed,99\n2,Bob,trial,3\n4,Dee,trial,\n";

    private static String definition(String name, String schedules) {
        return """
                schemaVersion: 1
                name: %s
                parameters:
                  minimum: { type: number, required: true }
                inputs:
                  people: { asset: people-csv }
                outputs:
                  copy: { asset: %s-output, format: csv }
                %s
                nodes:
                  - id: big
                    type: sql
                    inputs: [people]
                    query: SELECT * FROM people WHERE amount >= $minimum
                  - id: save
                    type: write
                    inputs: [big]
                    output: copy
                """.formatted(name, name, schedules);
    }

    @Test
    void schedulesFollowTheActiveVersionAndHonourTheirTimeZones() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            Instant at = Instant.now().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.SECONDS);
            String pipelineId = PipelineRunTest.create(api, admin, workspace, definition("nightly", """
                    schedules:
                      - cron: "0 * * * *"
                        parameters: { minimum: 5 }
                      - cron: "30 2 * * *"
                        timeZone: Asia/Kolkata
                        parameters: { minimum: 1 }
                      - at: "%s"
                        parameters: { minimum: 0 }""".formatted(at)));
            Instant published = Instant.now();

            JsonNode schedules = schedules(api, admin, workspace, pipelineId);
            assertThat(schedules).hasSize(3);
            assertThat(schedules.get(0).get("type").asString()).isEqualTo("CRON");
            assertThat(schedules.get(0).get("timeZone").asString()).isEqualTo("UTC");
            assertThat(instant(schedules.get(0), "nextFireAt"))
                    .isEqualTo(published.truncatedTo(ChronoUnit.HOURS).plus(Duration.ofHours(1)));
            // 02:30 in Kolkata (UTC+05:30) is 21:00 UTC.
            Instant kolkata = instant(schedules.get(1), "nextFireAt");
            assertThat(kolkata.atZone(ZoneOffset.UTC).toLocalTime()).isEqualTo(LocalTime.of(21, 0));
            assertThat(kolkata.atZone(ZoneId.of("Asia/Kolkata")).toLocalTime()).isEqualTo(LocalTime.of(2, 30));
            assertThat(kolkata).isBetween(published, published.plus(Duration.ofDays(1)));
            assertThat(schedules.get(1).get("parameters").toString()).isEqualTo("{\"minimum\":1}");
            assertThat(schedules.get(2).get("type").asString()).isEqualTo("ONCE");
            assertThat(instant(schedules.get(2), "at")).isEqualTo(at);
            assertThat(instant(schedules.get(2), "nextFireAt")).isEqualTo(at);
            assertThat(schedules.findValuesAsString("state")).containsOnly("ACTIVE");

            // A new active version replaces all of them; the old rows stay as REPLACED.
            String base = "/api/v2/workspaces/" + workspace + "/pipelines/" + pipelineId;
            HttpResponse<String> second = api.post(admin, base + "/versions", PipelineApiTest.definition("YAML",
                    definition("nightly", """
                            schedules:
                              - cron: "15 6 * * 1"
                                timeZone: America/New_York
                                parameters: { minimum: 2 }"""), null));
            assertThat(second.statusCode()).as(second.body()).isEqualTo(201);
            JsonNode replaced = schedules(api, admin, workspace, pipelineId);
            assertThat(replaced).hasSize(1);
            Instant monday = instant(replaced.get(0), "nextFireAt");
            ZonedDateTime newYork = monday.atZone(ZoneId.of("America/New_York"));
            assertThat(newYork.getDayOfWeek()).isEqualTo(java.time.DayOfWeek.MONDAY);
            assertThat(newYork.toLocalTime()).isEqualTo(LocalTime.of(6, 15));
            assertThat(states(api)).containsEntry("REPLACED", 3L).containsEntry("ACTIVE", 1L);

            // A draft does not touch them; activating version 1 again brings its schedules back.
            HttpResponse<String> draft = api.post(admin, base + "/versions", PipelineApiTest.definition("YAML",
                    definition("nightly", ""), true));
            assertThat(draft.statusCode()).as(draft.body()).isEqualTo(201);
            assertThat(schedules(api, admin, workspace, pipelineId)).hasSize(1);
            assertThat(api.post(admin, base + "/versions/1/activate", null).statusCode()).isEqualTo(200);
            assertThat(schedules(api, admin, workspace, pipelineId)).hasSize(3);
            assertThat(states(api)).containsEntry("REPLACED", 4L).containsEntry("ACTIVE", 3L);

            // Invalid schedules are definition errors, with the pointer of the schedule.
            HttpResponse<String> invalid = api.post(admin, "/api/v2/workspaces/" + workspace + "/pipelines",
                    PipelineApiTest.definition("YAML", definition("broken", """
                            schedules:
                              - cron: "61 * * * *"
                                parameters: { minimum: 1 }
                              - cron: "0 2 * * *"
                                timeZone: Mars/Olympus
                                parameters: { minimum: 1 }
                              - cron: "0 2 * * *"
                              - at: "2027-01-01T00:00:00Z"
                                parameters: { minimum: "many", other: 1 }"""), null));
            assertThat(invalid.statusCode()).isEqualTo(422);
            JsonNode problems = JSON.readTree(invalid.body()).get("fieldErrors");
            List<String> found = new java.util.ArrayList<>();
            problems.forEach(p -> found.add(p.get("field").asString() + " " + p.get("code").asString()));
            assertThat(found).containsExactlyInAnyOrder("/schedules/0/cron SCHEDULE_INVALID",
                    "/schedules/1/timeZone SCHEDULE_INVALID", "/schedules/2/parameters/minimum PARAMETER_REQUIRED",
                    "/schedules/3/parameters/minimum PARAMETER_TYPE", "/schedules/3/parameters/other PARAMETER_UNKNOWN");
        }
    }

    @Test
    void aSlotMissedDuringDowntimeRunsOnceAndABusyPipelineSkipsItsSlot() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv",
                    "targetAssetName", "people-csv"), PEOPLE_CSV.getBytes(StandardCharsets.UTF_8));
            String pipelineId = PipelineRunTest.create(api, admin, workspace, definition("hourly", """
                    schedules:
                      - cron: "0 * * * *"
                        parameters: { minimum: 5 }"""));
            JsonNode schedule = schedules(api, admin, workspace, pipelineId).get(0);
            Instant slot = instant(schedule, "nextFireAt");

            // The application was stopped for more than five slots.
            MutableClock clock = new MutableClock(slot.plus(Duration.ofHours(5)).plus(Duration.ofMinutes(10)));
            ScheduleService schedules = schedules(api, clock);
            assertThat(schedules.fireDue()).isEqualTo(1);
            assertThat(runCount(api)).isEqualTo(1);
            JsonNode fired = schedules(api, admin, workspace, pipelineId).get(0);
            assertThat(fired.get("lastOutcome").asString()).isEqualTo("STARTED");
            assertThat(instant(fired, "lastFiredAt")).isEqualTo(clock.instant());
            assertThat(instant(fired, "nextFireAt")).isEqualTo(slot.plus(Duration.ofHours(6)));
            String runId = fired.get("lastRunId").asString();
            assertThat(api.jdbc().sql("SELECT schedule_id FROM execution_jobs WHERE job_id = :id")
                    .param("id", UUID.fromString(runId)).query(UUID.class).single())
                    .isEqualTo(UUID.fromString(fired.get("scheduleId").asString()));
            assertThat(schedules.fireDue()).isZero();

            // The next slot comes while the run is still queued: no second run, the schedule moves on.
            clock.advance(Duration.ofHours(1));
            assertThat(schedules.fireDue()).isEqualTo(1);
            assertThat(runCount(api)).isEqualTo(1);
            JsonNode skipped = schedules(api, admin, workspace, pipelineId).get(0);
            assertThat(skipped.get("lastOutcome").asString()).isEqualTo("NOT_STARTED");
            assertThat(skipped.get("lastFailureCode").asString()).isEqualTo("JOB_CONFLICT");
            assertThat(skipped.get("lastRunId").isNull()).isTrue();
            assertThat(instant(skipped, "nextFireAt")).isEqualTo(slot.plus(Duration.ofHours(7)));

            // The scheduled run is an ordinary run of the active version with the schedule's values.
            api.app.getBean(JobEngine.class).runAvailable();
            JsonNode run = PipelineRunTest.run(api, admin, workspace, pipelineId, runId);
            assertThat(run.get("state").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
            assertThat(run.get("trigger").asString()).isEqualTo("SCHEDULE");
            assertThat(run.get("scheduleId").asString()).isEqualTo(fired.get("scheduleId").asString());
            assertThat(run.get("parameters").toString()).isEqualTo("{\"minimum\":5}");
            assertThat(PipelineRunTest.step(run.get("steps"), "big").get("rowCount").asLong()).isEqualTo(3);
            assertThat(api.jdbc().sql("SELECT payload->'actor'->>'type' FROM platform_outbox WHERE event_type = 'pipelines.run.requested'")
                    .query(String.class).list()).containsOnly("SYSTEM");
        }
    }

    @Test
    void aOneTimeScheduleFiresOnceAndFinishes() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv",
                    "targetAssetName", "people-csv"), PEOPLE_CSV.getBytes(StandardCharsets.UTF_8));
            Instant at = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
            String pipelineId = PipelineRunTest.create(api, admin, workspace, definition("once", """
                    schedules:
                      - at: "%s"
                        parameters: { minimum: 0 }
                      - at: "2020-01-01T00:00:00Z"
                        parameters: { minimum: 0 }""".formatted(at)));
            JsonNode created = schedules(api, admin, workspace, pipelineId);
            // An instant that had passed when the version became active never fires.
            assertThat(created.get(1).get("state").asString()).isEqualTo("FINISHED");
            assertThat(created.get(1).get("nextFireAt").isNull()).isTrue();

            MutableClock clock = new MutableClock(at.plus(Duration.ofHours(3)));
            ScheduleService schedules = schedules(api, clock);
            assertThat(schedules.fireDue()).isEqualTo(1);
            assertThat(schedules.fireDue()).isZero();
            clock.advance(Duration.ofDays(30));
            assertThat(schedules.fireDue()).isZero();
            JsonNode once = schedules(api, admin, workspace, pipelineId).get(0);
            assertThat(once.get("state").asString()).isEqualTo("FINISHED");
            assertThat(once.get("lastOutcome").asString()).isEqualTo("STARTED");
            assertThat(once.get("nextFireAt").isNull()).isTrue();
            assertThat(runCount(api)).isEqualTo(1);
        }
    }

    // ---- helpers ----

    /** A schedule service on the application's database and handler, with a hand-moved clock. */
    private static ScheduleService schedules(V2Api api, MutableClock clock) {
        return new ScheduleService(new JdbcScheduleRepository(api.jdbc()),
                () -> List.of(api.app.getBean(PipelineScheduling.class)),
                new TransactionTemplate(api.app.getBean(PlatformTransactionManager.class)), clock);
    }

    private static JsonNode schedules(V2Api api, Client admin, String workspace, String pipelineId) throws Exception {
        HttpResponse<String> response = api.get(admin, "/api/v2/workspaces/" + workspace + "/pipelines/" + pipelineId
                + "/schedules");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).get("items");
    }

    private static Map<String, Long> states(V2Api api) {
        Map<String, Long> states = new java.util.TreeMap<>();
        api.jdbc().sql("SELECT state, count(*) AS n FROM execution_schedules GROUP BY state").query()
                .listOfRows().forEach(row -> states.put((String) row.get("state"), ((Number) row.get("n")).longValue()));
        return states;
    }

    private static long runCount(V2Api api) {
        return api.jdbc().sql("SELECT count(*) FROM execution_jobs WHERE kind = 'PIPELINE_RUN'").query(Long.class)
                .single();
    }

    private static Instant instant(JsonNode node, String field) {
        return Instant.parse(node.get(field).asString());
    }
}
