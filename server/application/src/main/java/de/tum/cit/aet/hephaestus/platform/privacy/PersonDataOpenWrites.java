package de.tum.cit.aet.hephaestus.platform.privacy;

import io.micrometer.core.instrument.Counter;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The wait of an admitted erasure for the transactions that were open at its admission (#6793). Such a transaction can
 * have read no restriction, so its rows can appear after the admission selected the person's data. The erasure waits
 * until each of them ended, and then selects again.
 *
 * <p>The bound is the transaction id of the pass that records it, after the admission committed. A transaction that
 * wrote before then has a lower id. {@code pg_snapshot_xmax} would not do: it follows the last transaction that ended,
 * so an open writer can have a higher id.
 *
 * <p>Every open transaction with an id holds the wait, whatever it writes: also one in another database of the cluster,
 * and a prepared transaction.
 *
 * <p>A transaction that has only read until now has no id, but it can read no restriction and write later. So each
 * transaction of the server's own role that began before the wait also holds it. The start of the wait is after the
 * admission committed, so a transaction that begins later reads the restriction. A dump has another role and holds
 * nothing.
 */
public final class PersonDataOpenWrites {
    private static final Logger log = LoggerFactory.getLogger(PersonDataOpenWrites.class);

    /** A transaction that was open at the admission was still open after {@link #LIMIT}. */
    public static final String NOT_ENDED = "OPEN_WRITES_NOT_ENDED";

    /**
     * The wait's cap, the same as that of the erasure's other waits. The server ends its own idle transactions within a
     * minute, so normally only a long job outside it or an abandoned prepared transaction gets here. The request then
     * stops for an administrator instead of going on: no step has run, the restriction stays, and no receipt claims rows
     * that the open transaction can still commit. Only a request that an earlier release admitted can have run steps
     * before the wait. Resume records a new bound.
     */
    public static final Duration LIMIT = PersonDataReplyDeletions.LIMIT;

    /** How long the pass that records the bound looks for its end, because most writers end in milliseconds. */
    private static final Duration FIRST_LOOK = Duration.ofSeconds(2);

    private static final Duration POLL = Duration.ofMillis(50);

    private PersonDataOpenWrites() {}

    private record Bound(String transaction, Instant start, boolean recordedNow) {}

    /**
     * Whether the pass must end because a transaction of the admission's time is still open. The request then waits
     * for its next check, or it stopped at the limit. When another pass or a Resume moved the request on meanwhile, this
     * pass goes on to the copy fence, which lets one pass work at a time. Call it outside a transaction and before that
     * fence, so that a wait holds up no capture.
     *
     * @param limit how long the request waits before it stops, {@link #LIMIT} in the server
     */
    static boolean holdUp(
            UUID id,
            PersonDataRequestRepository requests,
            TransactionTemplate tx,
            JdbcTemplate jdbc,
            Duration limit,
            Counter failures) {
        Bound bound = tx.execute(status -> {
            var r = requests.lock(id).orElseThrow();
            if (needsNoWait(r)) return null;
            String recorded = r.getOpenWritesBound();
            Instant start = r.getWaitingSince();
            if (recorded != null && start != null && !ofAnotherCluster(recorded, jdbc))
                return new Bound(recorded, start, false);
            String current =
                    Objects.requireNonNull(jdbc.queryForObject("SELECT pg_current_xact_id()::text", String.class));
            // A request that an earlier release admitted can carry the start of another wait.
            r.stopWaiting();
            r.setOpenWritesBound(current);
            Instant now = databaseTime(jdbc);
            r.waitFor(PersonDataRequest.WaitingFor.OPEN_WRITES, now, now.plus(PersonDataReplyDeletions.CHECK_AGAIN));
            requests.saveAndFlush(r);
            return new Bound(current, now, true);
        });
        if (bound == null || ended(bound, jdbc)) return false;
        Boolean stopped = tx.execute(status -> {
            var r = requests.lock(id).orElseThrow();
            if (needsNoWait(r)) return null;
            Instant now = databaseTime(jdbc);
            r.waitFor(PersonDataRequest.WaitingFor.OPEN_WRITES, now, now.plus(PersonDataReplyDeletions.CHECK_AGAIN));
            boolean late =
                    !Objects.requireNonNull(r.getWaitingSince()).plus(limit).isAfter(now);
            if (late) r.fail(NOT_ENDED);
            requests.saveAndFlush(r);
            return late;
        });
        if (stopped == null) return false;
        if (stopped) {
            failure(id, NOT_ENDED, failures)
                    .log("Person data erasure stopped: a transaction that was open at its start did not end; end it,"
                            + " and an instance admin must resume the erasure");
        }
        return true;
    }

    /**
     * Records that a request's data was just selected again. The first time, this ends the wait. A later time, after an
     * upgrade that registered a store, a wait for another reason keeps its start. As on a Resume, a new copy outside
     * Hephaestus stops the erasure: the administrator confirmed it without this copy.
     *
     * @param confirmed whether a confirmation covers every copy that the new selection lists, apart from {@code late}
     * @param late the record of {@link ListedCopies#late} with the new selection
     * @return whether the steps may start
     */
    static boolean selectedAgain(
            PersonDataRequest r, boolean confirmed, @Nullable String late, JdbcTemplate jdbc, Counter failures) {
        if (r.getSelectedAgainAt() == null) r.stopWaiting();
        r.setSelectedAgainAt(databaseTime(jdbc));
        r.setListedCopiesJson(late);
        if (confirmed) return true;
        stopForCopy(r, failures);
        return false;
    }

    /** Stops the request for a copy outside Hephaestus that nobody confirmed. */
    static void stopForCopy(PersonDataRequest r, Counter failures) {
        r.fail(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        failure(r.getId(), PersonDataService.WAITING_FOR_ADMINISTRATOR, failures)
                .log("Person data erasure stopped for a copy outside Hephaestus that it found after its start; an"
                        + " instance admin must resume it");
    }

    private static LoggingEventBuilder failure(UUID request, String code, Counter failures) {
        failures.increment();
        return log.atError()
                .addKeyValue("event.name", "person_data.erasure.failed")
                .addKeyValue("person_data.request.id", request)
                .addKeyValue("person_data.failure_code", code)
                .addKeyValue("person_data.failure_recorded", true);
    }

    /** The database clock, which every runtime shares. */
    static Instant databaseTime(JdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
    }

    /**
     * Whether the request still waits, read once the pass holds the copy fence. The pass can have seen a stopped
     * request in {@link #holdUp}, or the wait of an earlier start. A Resume before the pass got the fence starts a new
     * wait, which no pass has begun or which has not ended.
     */
    static boolean waits(PersonDataRequest r, JdbcTemplate jdbc) {
        String bound = r.getOpenWritesBound();
        Instant start = r.getWaitingSince();
        return bound == null || start == null || !passed(bound, start, jdbc);
    }

    /** Whether the request needs no wait: another pass or a resume moved it on. */
    private static boolean needsNoWait(PersonDataRequest r) {
        return r.getState() != PersonDataRequest.State.ERASING || r.getSelectedAgainAt() != null;
    }

    /**
     * Whether the bound cannot come from this cluster, as after a logical restore into a new one. The transaction that
     * recorded a bound here has ended, so the snapshot's upper limit is above it. No wait would end at such a bound.
     */
    private static boolean ofAnotherCluster(String recorded, JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT ?::xid8>=pg_snapshot_xmax(pg_current_snapshot())", Boolean.class, recorded));
    }

    private static boolean ended(Bound bound, JdbcTemplate jdbc) {
        long deadline = System.nanoTime() + (bound.recordedNow() ? FIRST_LOOK.toNanos() : 0);
        while (true) {
            if (passed(bound.transaction(), bound.start(), jdbc)) return true;
            if (System.nanoTime() - deadline >= 0) return false;
            try {
                Thread.sleep(POLL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** Whether every transaction up to the bound ended, and every one of the server that began before the start. */
    private static boolean passed(String bound, Instant start, JdbcTemplate jdbc) {
        boolean begunBefore = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM pg_stat_activity WHERE datname=current_database() AND usename=current_user
                  AND pid<>pg_backend_pid() AND xact_start<?)
                """, Boolean.class, Timestamp.from(start)));
        // The lowest open transaction id. A comparison of xid8 values does not wrap around.
        return !begunBefore
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT pg_snapshot_xmin(pg_current_snapshot())>?::xid8", Boolean.class, bound));
    }
}
