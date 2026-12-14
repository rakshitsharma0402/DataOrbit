package io.github.rakshitsharma0402.dataorbit.execution.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.CronSchedule;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewSchedule;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleFiring;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleState;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Schedules (#116; specification 03, section 3.6). {@link #fireDue()} fires every active schedule whose
 * slot has come: the schedule's handler creates the job and, in the same transaction, moves the
 * schedule to its first slot after <em>now</em>, so the slots missed while the application was stopped
 * become one run, not one run per slot. When no job can start (the previous run is still active, the
 * plan fails), the schedule still moves on and records why.
 */
public final class ScheduleService implements ScheduleCommands, ScheduleQueries {

    private static final Logger LOG = LoggerFactory.getLogger(ScheduleService.class);
    /** The most schedules fired in one pass; the rest wait for the next pass. */
    static final int BATCH = 100;
    static final String NOT_CLAIMED = "SCHEDULE_NOT_CLAIMED";
    static final String FIRE_FAILED = "SCHEDULE_FIRE_FAILED";
    static final String NO_HANDLER = "SCHEDULE_NO_HANDLER";

    private final ScheduleRepository repository;
    private final Supplier<List<ScheduleHandler>> handlers;
    private final TransactionOperations transactions;
    private final Clock clock;

    public ScheduleService(ScheduleRepository repository, Supplier<List<ScheduleHandler>> handlers,
            TransactionOperations transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.handlers = Objects.requireNonNull(handlers, "handlers");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public List<ScheduleView> replace(WorkspaceContext context, JobKind kind, UUID subjectId,
            List<NewSchedule> schedules) {
        Objects.requireNonNull(context, "context");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Schedules are replaced in the transaction of the change they follow");
        }
        Instant now = clock.instant();
        List<Planned> planned = new ArrayList<>();
        for (NewSchedule schedule : schedules) {
            planned.add(plan(schedule, now));
        }
        repository.replaceAll(context.workspaceId(), kind, subjectId, now);
        AccountId createdBy = context.principal() instanceof Principal.AccountPrincipal account
                ? account.accountId() : null;
        for (Planned p : planned) {
            repository.insert(UUID.randomUUID(), context.workspaceId(), kind, subjectId, p.schedule(), p.state(),
                    p.next(), createdBy, now);
        }
        return repository.current(context.workspaceId(), kind, subjectId);
    }

    private record Planned(NewSchedule schedule, ScheduleState state, Instant next) {
    }

    private static Planned plan(NewSchedule schedule, Instant now) {
        if (schedule.cron() != null) {
            Instant next = CronSchedule.parse(schedule.cron(), schedule.timeZone()).nextAfter(now);
            return new Planned(schedule, next == null ? ScheduleState.FINISHED : ScheduleState.ACTIVE, next);
        }
        return schedule.runAt().isAfter(now)
                ? new Planned(schedule, ScheduleState.ACTIVE, schedule.runAt())
                : new Planned(schedule, ScheduleState.FINISHED, null);
    }

    @Override
    public List<ScheduleView> current(WorkspaceId workspaceId, JobKind kind, UUID subjectId) {
        return repository.current(workspaceId, kind, subjectId);
    }

    /**
     * Fires the schedules that are due now. Never throws for one schedule's failure.
     *
     * @return how many schedules were fired (whether or not they started a job)
     */
    public int fireDue() {
        Instant now = clock.instant();
        List<ScheduleView> due = repository.due(now, BATCH);
        for (ScheduleView schedule : due) {
            fire(schedule, now);
        }
        return due.size();
    }

    private void fire(ScheduleView schedule, Instant now) {
        Instant next = schedule.once() ? null
                : CronSchedule.parse(schedule.cron(), schedule.timeZone()).nextAfter(now);
        Firing firing = new Firing(schedule, next, now);
        ScheduleHandler handler = handlers.get().stream().filter(h -> h.kind() == schedule.kind()).findFirst()
                .orElse(null);
        String failure;
        if (handler == null) {
            failure = NO_HANDLER;
        } else {
            try {
                handler.fire(firing);
                if (firing.claimed) {
                    return;
                }
                failure = NOT_CLAIMED;
                LOG.error("The handler of schedule {} returned without claiming its slot", schedule.scheduleId());
            } catch (DataOrbitException e) {
                failure = e.errorCode().code();
            } catch (RuntimeException e) {
                LOG.warn("Schedule {} could not start a job: {}", schedule.scheduleId(), e.getClass().getSimpleName());
                failure = FIRE_FAILED;
            }
        }
        String code = failure;
        Integer changed = transactions.execute(status -> repository.advance(schedule.scheduleId(),
                schedule.nextFireAt(), next, now, "NOT_STARTED", null, code));
        if (changed != null && changed == 1) {
            LOG.info("Schedule {} fired without starting a job ({})", schedule.scheduleId(), code);
        }
    }

    private final class Firing implements ScheduleFiring {
        private final ScheduleView schedule;
        private final Instant next;
        private final Instant now;
        private boolean claimed;

        Firing(ScheduleView schedule, Instant next, Instant now) {
            this.schedule = schedule;
            this.next = next;
            this.now = now;
        }

        @Override
        public UUID scheduleId() {
            return schedule.scheduleId();
        }

        @Override
        public WorkspaceId workspaceId() {
            return schedule.workspaceId();
        }

        @Override
        public UUID subjectId() {
            return schedule.subjectId();
        }

        @Override
        public String parametersJson() {
            return schedule.parametersJson();
        }

        @Override
        public Instant slot() {
            return schedule.nextFireAt();
        }

        @Override
        public boolean claim(JobId jobId) {
            Objects.requireNonNull(jobId, "jobId");
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("A slot is claimed in the transaction that creates its job");
            }
            boolean done = repository.advance(schedule.scheduleId(), schedule.nextFireAt(), next, now, "STARTED",
                    jobId.value(), null) == 1;
            if (done) {
                TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                claimed = true;
                            }
                        });
            }
            return done;
        }
    }
}
