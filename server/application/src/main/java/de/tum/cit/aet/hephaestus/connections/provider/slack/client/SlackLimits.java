package de.tum.cit.aet.hephaestus.connections.provider.slack.client;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Slack limits each method of a team on its own. It names no remaining count, not even on a successful answer, so all that
 * is known of a limit is the wait that a refusal asks for.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackLimits {
    private static final int LIMITED = 429;
    private static final long LONGEST_WAIT_SECONDS = Duration.ofDays(1).toSeconds();

    private final ProviderLimits limits;
    private final MeterRegistry meters;
    private final Clock clock;

    SlackLimits(ProviderLimits limits, MeterRegistry meters, Clock clock) {
        this.limits = limits;
        this.meters = meters;
        this.clock = ControlledClock.operationalClock(clock);
    }

    /** @throws ThrottleException while this method must wait. Such a call does not leave, so it does not count */
    void check(@Nullable String team, String method) {
        limits.check(nameOf(team, method));
    }

    /** @throws ThrottleException if this answer is the refusal of a limit */
    void answered(@Nullable String team, String method, int status, @Nullable String retryAfter) {
        if (status != LIMITED) return;
        meters.counter(ConnectionMetricNames.SLACK_LIMITED, "method", method).increment();
        Instant now = clock.instant();
        Instant until = now.plusSeconds(seconds(retryAfter));
        limits.observed(nameOf(team, method), RateLimitSnapshot.observed(null, null, null, now, until));
        throw new ThrottleException(until);
    }

    /** The latest wait of any method of this team; empty if Slack never limited one. */
    Optional<RateLimitSnapshot> latest(String team) {
        String prefix = nameOf(team, "");
        return limits.latest(name -> name.startsWith(prefix));
    }

    /** A call that finds out its team, or a sign-in, falls under the method alone. */
    private static String nameOf(@Nullable String team, String method) {
        return "slack " + (team == null ? "" : team + " ") + method;
    }

    /** Slack sends whole seconds with each refusal. Anything else waits one second. */
    private static long seconds(@Nullable String retryAfter) {
        String value = retryAfter == null ? "" : retryAfter.trim();
        if (!value.matches("[0-9]+")) return 1;
        return value.length() > 9 ? LONGEST_WAIT_SECONDS : Math.min(Long.parseLong(value), LONGEST_WAIT_SECONDS);
    }
}
