package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The names of Outline's limits, and what a refusal says about one.
 *
 * <p>Outline counts the calls of an API key by the address of the client, not by the key, and a route such as
 * {@code documents.export} can have a limit of its own ({@code server/middlewares/rateLimiter.ts}). So the name is the
 * server and the route, and two workspaces on one server share it. A route without its own limit learns the common one by
 * its own refusal.
 *
 * <p>Outline sends its headers only with a refusal. An accepted call says nothing about what is left.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineLimits {
    private static final Logger log = LoggerFactory.getLogger(OutlineLimits.class);

    private final ProviderLimits limits;
    private final MeterRegistry meters;
    private final Clock clock;

    OutlineLimits(ProviderLimits limits, MeterRegistry meters, Clock clock) {
        this.limits = limits;
        this.meters = meters;
        this.clock = ControlledClock.operationalClock(clock);
    }

    /** @throws ProviderReply.ThrottleException while Outline asked for a wait on this route */
    void check(String serverUrl, String route) {
        limits.check(name(serverUrl, route));
    }

    /** Remembers a 429 and gives the failure that carries its deadline. */
    ProviderReply.ThrottleException refused(
            String serverUrl, String route, WebClientResponseException.TooManyRequests refusal) {
        Instant now = clock.instant();
        // RateLimit-Reset is the text of a JavaScript date, which the classification does not read. Retry-After counts.
        Instant until = ProviderReply.classify(ProviderReply.signalOf(refusal), now)
                        instanceof ProviderReply.Throttled throttled
                ? throttled.until()
                : now.plus(ProviderReply.UNNAMED_WAIT);
        HttpHeaders headers = refusal.getHeaders();
        limits.observed(
                name(serverUrl, route),
                new RateLimitSnapshot(
                        count(headers, "RateLimit-Limit"), count(headers, "RateLimit-Remaining"), until, now, until));
        meters.counter(OutlineMetricNames.OUTLINE_API_RATELIMIT_THROTTLES, "route", route)
                .increment();
        log.warn("Outline limits our calls: route={}, until={}", route, until);
        return new ProviderReply.ThrottleException(until);
    }

    /** The refusal of this server with the longest wait, on any route; empty while Outline refused nothing since the start. */
    public Optional<RateLimitSnapshot> latest(String serverUrl) {
        String server = server(serverUrl);
        return limits.latest(name -> name.startsWith(server));
    }

    private static String name(String serverUrl, String route) {
        return server(serverUrl) + route;
    }

    /** Ends with a space, so that no server name is the beginning of another one. */
    private static String server(String serverUrl) {
        return OutlineOriginPolicy.originOf(serverUrl) + " ";
    }

    private static @Nullable Integer count(HttpHeaders headers, String name) {
        String value = headers.getFirst(name);
        return value != null && value.matches("[0-9]{1,9}") ? Integer.valueOf(value) : null;
    }
}
