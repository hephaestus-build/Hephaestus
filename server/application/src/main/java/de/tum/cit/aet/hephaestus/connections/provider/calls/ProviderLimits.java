package de.tum.cit.aet.hephaestus.connections.provider.calls;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * What the providers said about their limits. The adapter names the limit that a call falls under, because only it knows
 * what its provider counts by. This class stores, for each name, the lowest remaining count of the current window and the
 * latest time until which the provider asked us to wait.
 *
 * <p>It reserves no estimated cost: a call beyond the limit gets a refusal, and then we wait. Each server learns a limit
 * on its own, and a restart forgets it.
 */
@Component
public class ProviderLimits {
    /** A wrong header must not hold the calls or the window of a limit for longer. It is also how long an unused name is kept. */
    private static final Duration LONGEST_WAIT = Duration.ofDays(1);

    private final Map<String, RateLimitSnapshot> observed = new ConcurrentHashMap<>();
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

    public void observed(String limit, RateLimitSnapshot answer) {
        observed.values().removeIf(old -> old.observedAt().plus(LONGEST_WAIT).isBefore(answer.observedAt()));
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
                        last.limit(), last.remaining(), last.resetAt(), last.observedAt(), last.throttledUntil()));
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
                earlier(answer.resetAt(), latest),
                answer.observedAt(),
                earlier(answer.throttledUntil(), latest));
    }

    private static @Nullable Instant earlier(@Nullable Instant named, Instant latest) {
        return named == null || named.isBefore(latest) ? named : latest;
    }

    /** Answers arrive out of order, so an older window or a higher count never replaces what is known. */
    private static RateLimitSnapshot join(RateLimitSnapshot known, RateLimitSnapshot answer) {
        Instant reset = later(known.resetAt(), answer.resetAt());
        Integer remaining;
        if (known.remaining() == null || !isOfWindow(known, reset)) remaining = answer.remaining();
        else if (answer.remaining() == null || !isOfWindow(answer, reset)) remaining = known.remaining();
        else remaining = Integer.valueOf(Math.min(known.remaining(), answer.remaining()));
        return new RateLimitSnapshot(
                answer.limit() == null ? known.limit() : answer.limit(),
                remaining,
                reset,
                known.observedAt().isAfter(answer.observedAt()) ? known.observedAt() : answer.observedAt(),
                later(known.throttledUntil(), answer.throttledUntil()));
    }

    private static boolean isOfWindow(RateLimitSnapshot answer, @Nullable Instant reset) {
        return reset == null || reset.equals(answer.resetAt());
    }

    private static @Nullable Instant later(@Nullable Instant one, @Nullable Instant other) {
        if (one == null) return other;
        return other == null || one.isAfter(other) ? one : other;
    }
}
