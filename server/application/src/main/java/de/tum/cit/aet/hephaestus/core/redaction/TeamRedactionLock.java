package de.tum.cit.aet.hephaestus.core.redaction;

import de.tum.cit.aet.hephaestus.core.database.TeamRedactionLockStatement;
import de.tum.cit.aet.hephaestus.core.metrics.CoreMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The team redaction lock, {@code lock_team_redaction()}: one instance-wide lock that orders every redaction of team
 * text. Its function comment in the database states the rule that every taker follows. A Java taker takes it here,
 * after its version and result locks and right before its first team message or revision lock. Every taker waits
 * within the pool's lock bound and then gets a retryable {@code CannotAcquireLockException}: a request answers with a
 * conflict, and a person-data erasure leaves the step for a later pass. No taker waits without a bound, so a new taker
 * needs no check for a cycle that PostgreSQL cannot see. The wait is timed by taker, also when it gives up, and a long
 * one is logged.
 */
@Slf4j
@Component
public class TeamRedactionLock {

    /** Who waits for the lock: a closed set, so the timer's tag stays bounded. */
    public enum Taker {
        /** A workspace deletion. */
        WORKSPACE_PURGE,
        /** The person-data erasure step of team guidance. */
        TEAM_GUIDANCE_ERASURE,
        /** The person-data erasure step of team messages. */
        TEAM_MESSAGE_ERASURE,
        /** A member who takes back a question in a team review's discussion. */
        TEAM_QUESTION_WITHDRAWAL,
        /** A practice deletion, which cascades into the team guidance of the practice. */
        PRACTICE_DELETE,
        /** A writer of a team message that rests on another message, in shared mode. */
        TEAM_MESSAGE_WRITER,
        /** The writer of a team guidance revision, in shared mode. */
        TEAM_GUIDANCE_WRITER
    }

    private static final Duration LOGGED_WAIT = Duration.ofSeconds(1);

    private final TeamRedactionLockStatement statement;
    private final Map<Taker, Timer> waits = new EnumMap<>(Taker.class);

    public TeamRedactionLock(TeamRedactionLockStatement statement, MeterRegistry registry) {
        this.statement = statement;
        for (Taker taker : Taker.values())
            waits.put(
                    taker,
                    Timer.builder(CoreMetrics.TEAM_REDACTION_LOCK_WAIT)
                            .description("Time a taker waited for the team redaction lock")
                            .tag("taker", taker.name().toLowerCase(Locale.ROOT))
                            .serviceLevelObjectives(
                                    Duration.ofSeconds(1), Duration.ofSeconds(10), Duration.ofSeconds(60))
                            .register(registry));
    }

    /**
     * Takes the lock until the caller's transaction ends, within the pool's lock bound.
     *
     * @throws org.springframework.dao.CannotAcquireLockException when the holder outlasts the bound
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void take(Taker taker) {
        timed(taker, statement::takeWithinTheBound);
    }

    /**
     * Takes the lock in shared mode until the caller's transaction ends, within the pool's lock bound. Writers do not
     * block each other. The caller takes no redaction afterwards in the same transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void share(Taker taker) {
        timed(taker, statement::takeSharedWithinTheBound);
    }

    private void timed(Taker taker, Runnable take) {
        long started = System.nanoTime();
        try {
            take.run();
        } finally {
            Duration waited = Duration.ofNanos(System.nanoTime() - started);
            Objects.requireNonNull(waits.get(taker)).record(waited);
            if (waited.compareTo(LOGGED_WAIT) > 0)
                log.info("Waited for the team redaction lock: taker={}, waitMs={}", taker, waited.toMillis());
        }
    }
}
