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
 * after its version and result locks and right before its first team message or revision lock. A request waits within
 * the pool's lock bound and then fails with a retryable conflict; background work waits however long the holder runs.
 * The wait is timed by taker, a long one is logged, and an alert fires on one above a minute.
 */
@Slf4j
@Component
public class TeamRedactionLock {

    /** Who waits for the lock: a closed set, so the timer's tag stays bounded. */
    public enum Taker {
        /** A workspace deletion: a request, so it waits within the pool's bound. */
        WORKSPACE_PURGE(true),
        /** A person-data erasure step: background work. */
        TEAM_GUIDANCE_ERASURE(false),
        /** The person-data erasure step of team messages: background work. */
        TEAM_MESSAGE_ERASURE(false),
        /** A writer of a team message that rests on another message, in shared mode: it waits within the bound. */
        TEAM_MESSAGE_WRITER(true);

        private final boolean request;

        Taker(boolean request) {
            this.request = request;
        }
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

    /** Takes the lock until the caller's transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void take(Taker taker) {
        timed(taker, taker.request ? statement::takeWithinTheBound : statement::takeUnbounded);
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
        take.run();
        Duration waited = Duration.ofNanos(System.nanoTime() - started);
        Objects.requireNonNull(waits.get(taker)).record(waited);
        if (waited.compareTo(LOGGED_WAIT) > 0)
            log.info("Waited for the team redaction lock: taker={}, waitMs={}", taker, waited.toMillis());
    }
}
