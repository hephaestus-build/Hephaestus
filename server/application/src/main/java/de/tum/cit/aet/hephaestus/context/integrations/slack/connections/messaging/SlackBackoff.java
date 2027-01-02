package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The throttle budget of one Slack Web API operation: when the gateway waits until Slack takes a limited call again, and
 * when it gives up. {@link SlackCalls} never waits, so the gateway asks its budget after each limit
 * ({@link #awaitRetry}). It makes no difference whether this call or an earlier one met the limit.
 *
 * <p>The budget counts the time since it was made, on the monotonic clock: the calls as well as the waits. A limited call
 * is tried again only after its whole wait with its jitter, and only when that wait is at most the maximum wait and it
 * and the reserve for the next call still fit in the budget. Otherwise the limit is surfaced at once: the call is never
 * tried earlier than Slack asked, to fit a cap or the budget.
 * Thus no retry starts that the budget cannot hold, but each HTTP call keeps only its own deadline: a call already
 * running is not cut off when the budget ends.
 */
final class SlackBackoff {

    private static final Logger log = LoggerFactory.getLogger(SlackBackoff.class);

    /**
     * What one Web API call of the SDK may take: the requested call, and before it the {@code auth.test} with which
     * the SDK finds the team of a token that it has not seen (its team id cache), each within the gateway's HTTP call
     * deadline ({@link SlackCalls#LONGEST_CALL}).
     */
    private static final long NATIVE_OPERATION_RESERVE_MS = 2 * SlackCalls.LONGEST_CALL.toMillis();

    /**
     * Total time of a single interactive call, the calls and the {@code Retry-After} waits together; a throttle beyond
     * this gives up rather than blocking a request/worker thread unboundedly. With {@link #NATIVE_OPERATION_RESERVE_MS}
     * kept for the next call, a wait of up to about 10 s fits.
     */
    private static final long RATE_LIMIT_TOTAL_BUDGET_MS = 30_000L;

    /**
     * Never wait longer than this for a single {@code Retry-After}: a longer one surfaces the 429 — defends against an
     * absurd/hostile header.
     */
    private static final long RATE_LIMIT_MAX_WAIT_MS = 20_000L;

    /**
     * Wider bounds for history reads that no one waits on: the nightly history reconciliation and the Hephaestus reply
     * reconciler's history read. Slack's clamp on {@code conversations.history}/{@code conversations.replies} for
     * distributed non-Marketplace apps (1 request per minute) answers with {@code Retry-After: 60}, which the
     * interactive {@link #RATE_LIMIT_MAX_WAIT_MS} cap would refuse.
     */
    private static final long SYNC_RATE_LIMIT_MAX_WAIT_MS = 90_000L;

    private static final long SYNC_RATE_LIMIT_TOTAL_BUDGET_MS = 150_000L;

    private final SlackTime time;
    private final long maxWaitMs;
    private final long totalBudgetMs;
    private final long reserveMs;
    private final long startedNanos;
    private int attempt;

    /**
     * @param reserveMs what the next call may take; {@link #NATIVE_OPERATION_RESERVE_MS} for an SDK call
     */
    SlackBackoff(SlackTime time, long maxWaitMs, long totalBudgetMs, long reserveMs) {
        this.time = time;
        this.startedNanos = time.nanoTime();
        this.maxWaitMs = maxWaitMs;
        this.totalBudgetMs = totalBudgetMs;
        this.reserveMs = reserveMs;
    }

    /** The budget of a call that someone waits on ({@link #RATE_LIMIT_TOTAL_BUDGET_MS}), from now. */
    static SlackBackoff interactive(SlackTime time) {
        return new SlackBackoff(time, RATE_LIMIT_MAX_WAIT_MS, RATE_LIMIT_TOTAL_BUDGET_MS, NATIVE_OPERATION_RESERVE_MS);
    }

    /** The budget of a history read that no one waits on ({@link #SYNC_RATE_LIMIT_TOTAL_BUDGET_MS}), from now. */
    static SlackBackoff history(SlackTime time) {
        return new SlackBackoff(
                time, SYNC_RATE_LIMIT_MAX_WAIT_MS, SYNC_RATE_LIMIT_TOTAL_BUDGET_MS, NATIVE_OPERATION_RESERVE_MS);
    }

    /**
     * Waits until Slack takes the call again, when the budget admits it.
     *
     * @param until when Slack takes the call again
     * @return {@code true} when the call may be tried again; {@code false} when the budget refuses the wait, or the
     *     thread was interrupted while it waited (the interrupt flag stays set for the caller)
     */
    boolean awaitRetry(Instant until) {
        long retryAfterMs = millisUntil(until, time.now());
        long waitMs = withJitter(retryAfterMs, ++attempt);
        long budgetLeftMs = totalBudgetMs - TimeUnit.NANOSECONDS.toMillis(time.nanoTime() - startedNanos);
        if (waitMs > maxWaitMs || waitMs + reserveMs > budgetLeftMs) {
            // Slack's wait is beyond the cap, or it and the next call do not fit in what is left.
            return false;
        }
        log.warn(
                "Slack limits this call; backing off {} ms before retry (attempt {}, budget left {} ms)",
                waitMs,
                attempt,
                budgetLeftMs);
        sleep(waitMs);
        // Interrupted mid-backoff (e.g. a shutting-down worker thread): stop retrying immediately rather than spinning
        // the rest of the budget in a tight loop.
        return !Thread.currentThread().isInterrupted();
    }

    /** Rounded up, so that a call never leaves before {@code until}. */
    static long millisUntil(Instant until, Instant now) {
        return Math.max(0, Duration.between(now, until).plusNanos(999_999).toMillis());
    }

    /**
     * Honor {@code retryAfterMs} plus a small jitter; the caller refuses the result beyond its maximum wait. When
     * Slack asked for no wait, fall back to a mild exponential backoff. Jitter avoids a thundering herd of replicas
     * retrying in lockstep.
     */
    private static long withJitter(long retryAfterMs, int attempt) {
        long base = retryAfterMs > 0 ? retryAfterMs : 1000L * (1L << Math.min(attempt - 1, 4));
        return base + ThreadLocalRandom.current().nextLong(0L, 250L);
    }

    private void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            time.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
