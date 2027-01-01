package de.tum.cit.aet.hephaestus.context.connections.integrations.calls;

import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * What the providers said about their limits. The adapter names the limit that a call falls under, because only it knows
 * what its provider counts by. This class stores, for each name, the lowest remaining count of the current window and the
 * latest time until which the provider asked us to wait. If the provider names no end of the window, it stores the newest
 * count.
 *
 * <p>It reserves no estimated cost: a call beyond the limit gets a refusal, and then we wait. Each server learns a limit
 * on its own, and a restart forgets it.
 */
@Component
public class ProviderLimits {
    /** A wrong header must not hold the calls of a limit for longer. It is also how long an unused name is kept. */
    private static final Duration LONGEST_WAIT = Duration.ofDays(1);

    /** A refusal can come without a time. The waits for it double from {@link ProviderReply#UNNAMED_WAIT} up to this one. */
    private static final Duration LONGEST_UNNAMED_WAIT = Duration.ofMinutes(15);

    /** The last refusal without a time under one name, and the wait that followed it. */
    private record Unnamed(Instant refusedAt, Duration pause) {}

    private final Map<String, RateLimitSnapshot> observed = new ConcurrentHashMap<>();
    private final Map<String, Unnamed> unnamed = new ConcurrentHashMap<>();
    private final Clock clock;

    public ProviderLimits(Clock clock) {
        // An evaluation's scenario time must not end a real wait.
        this.clock = ControlledClock.operationalClock(clock);
    }

    /** @throws ProviderReply.ThrottleException while calls under this limit must wait */
    public void check(String limit) {
        var last = observed.get(limit);
        Instant until = last == null ? null : last.throttledUntil();
        if (until != null && clock.instant().isBefore(until)) throw new ProviderReply.ThrottleException(until);
    }

    /**
     * A refusal that names no time: one minute, and twice as long after each repetition. Calls that were under way
     * together are one refusal, so a call that began before the last one makes the wait no longer.
     *
     * @return until when the calls under this limit must wait
     */
    public Instant refusedWithoutTime(String limit, Instant askedAt) {
        Instant now = clock.instant();
        var last = Objects.requireNonNull(unnamed.merge(
                limit,
                new Unnamed(now, ProviderReply.UNNAMED_WAIT),
                (known, first) ->
                        askedAt.isAfter(known.refusedAt()) ? new Unnamed(now, longer(known.pause())) : known));
        Instant until = last.refusedAt().plus(last.pause());
        observed(limit, new RateLimitSnapshot(null, null, null, now, until));
        return until;
    }

    /** An answer to a call that began after the last refusal without a time ends the row of growing waits. */
    public void accepted(String limit, Instant askedAt) {
        unnamed.computeIfPresent(limit, (name, last) -> askedAt.isAfter(last.refusedAt()) ? null : last);
    }

    private static Duration longer(Duration wait) {
        Duration twice = wait.multipliedBy(2);
        return twice.compareTo(LONGEST_UNNAMED_WAIT) > 0 ? LONGEST_UNNAMED_WAIT : twice;
    }

    public void observed(String limit, RateLimitSnapshot answer) {
        observed.values().removeIf(old -> old.observedAt().plus(LONGEST_WAIT).isBefore(answer.observedAt()));
        unnamed.values().removeIf(old -> old.refusedAt().plus(LONGEST_WAIT).isBefore(answer.observedAt()));
        observed.merge(limit, capped(answer), ProviderLimits::join);
    }

    /**
     * The observation with the longest wait under the names that {@code limits} accepts, or the newest one when none must
     * wait. Empty when none was limited or measured.
     */
    public Optional<RateLimitSnapshot> latest(Predicate<String> limits) {
        return observed.entrySet().stream()
                .filter(entry -> limits.test(entry.getKey()))
                .map(Map.Entry::getValue)
                .max(Comparator.comparing(this::remainingWait).thenComparing(RateLimitSnapshot::observedAt))
                .map(last -> RateLimitSnapshot.observed(
                        last.limit(),
                        last.remaining(),
                        last.resetAt(),
                        last.observedAt(),
                        last.throttledUntil(),
                        clock.instant()));
    }

    private Duration remainingWait(RateLimitSnapshot last) {
        Instant now = clock.instant();
        Instant until = last.throttledUntil();
        return until == null || until.isBefore(now) ? Duration.ZERO : Duration.between(now, until);
    }

    private static RateLimitSnapshot capped(RateLimitSnapshot answer) {
        Instant latest = answer.observedAt().plus(LONGEST_WAIT);
        return new RateLimitSnapshot(
                answer.limit(),
                answer.remaining(),
                // A window that ends so late is a wrong header. Kept, it would make each correct answer an older one.
                isAfter(answer.resetAt(), latest) ? null : answer.resetAt(),
                answer.observedAt(),
                isAfter(answer.throttledUntil(), latest) ? latest : answer.throttledUntil());
    }

    private static boolean isAfter(@Nullable Instant named, Instant latest) {
        return named != null && named.isAfter(latest);
    }

    /**
     * Answers arrive out of order, so an older window or a higher count never replaces what is known. Without the end of
     * a window nothing tells two windows apart, so the newer count is the one that holds.
     */
    private static RateLimitSnapshot join(RateLimitSnapshot known, RateLimitSnapshot answer) {
        Instant reset = later(known.resetAt(), answer.resetAt());
        return new RateLimitSnapshot(
                answer.limit() == null ? known.limit() : answer.limit(),
                reset == null ? newer(known, answer) : lower(remainingIn(reset, known), remainingIn(reset, answer)),
                reset,
                known.observedAt().isAfter(answer.observedAt()) ? known.observedAt() : answer.observedAt(),
                later(known.throttledUntil(), answer.throttledUntil()));
    }

    /** The count of {@code answer}, or null if it belongs to another window than the one that ends at {@code reset}. */
    private static @Nullable Integer remainingIn(Instant reset, RateLimitSnapshot answer) {
        return reset.equals(answer.resetAt()) ? answer.remaining() : null;
    }

    private static @Nullable Integer newer(RateLimitSnapshot known, RateLimitSnapshot answer) {
        boolean keep = answer.remaining() == null || known.observedAt().isAfter(answer.observedAt());
        return keep && known.remaining() != null ? known.remaining() : answer.remaining();
    }

    private static @Nullable Integer lower(@Nullable Integer one, @Nullable Integer other) {
        if (one == null) return other;
        return other == null || one <= other ? one : other;
    }

    private static @Nullable Instant later(@Nullable Instant one, @Nullable Instant other) {
        if (one == null) return other;
        return other == null || one.isAfter(other) ? one : other;
    }
}
