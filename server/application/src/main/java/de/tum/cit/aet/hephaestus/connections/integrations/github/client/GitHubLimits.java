package de.tum.cit.aet.hephaestus.connections.integrations.github.client;

import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * The names of GitHub's limits, and what an answer says about one.
 *
 * <p>GitHub counts by installation, by the user of a token, and by App. A credential has one count for each group of
 * calls, such as {@code core} for REST, and secondary limits that count all its calls together. A spent {@code core}
 * count holds only the calls that check it. Another spent count holds the whole credential, because a call does not know
 * beforehand under which count it falls. A secondary limit does too, because the answer does not say which rule it was.
 */
@Component
public class GitHubLimits {
    /** A group of calls that GitHub counts together. */
    public enum Count {
        REST("core"),
        GRAPHQL("graphql");

        private final String resource;

        Count(String resource) {
            this.resource = resource;
        }
    }

    private final ProviderLimits limits;
    private final Counter received;
    private final Clock clock;

    public GitHubLimits(ProviderLimits limits, MeterRegistry meters, Clock clock) {
        this.limits = limits;
        this.received = meters.counter(GitHubConnectionMetricNames.LIMITS);
        this.clock = ControlledClock.operationalClock(clock);
    }

    /** GitHub counts public calls without a token together by the address that sends them. */
    static String unauthenticated() {
        return name("unauthenticated");
    }

    public static String installation(long installationId) {
        return name("installation " + installationId);
    }

    public static String app(long appId) {
        return name("app " + appId);
    }

    /** The token itself must not be in a name, because names reach logs and the status page. */
    public static String user(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return name("user " + HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Ends with a space, so that no name is the beginning of another one. */
    private static String name(String credential) {
        return GitHubRestApi.BASE_URL + " " + credential + " ";
    }

    public Instant now() {
        return clock.instant();
    }

    /** @throws ProviderReply.ThrottleException while a call of this count must wait */
    public void check(String credential, Count count) {
        limits.check(credential);
        limits.check(credential + count.resource);
    }

    /**
     * Learns from the answer to a call that began at {@code askedAt}. A failure of GitHub's servers says nothing about a
     * limit.
     *
     * @return the wait that GitHub asks for, or null if this call met no limit
     */
    public ProviderReply.@Nullable ThrottleException answered(
            String credential, Count count, Instant askedAt, ProviderReply.Signal answer) {
        Map<String, String> headers = answer.headers();
        // A REST call can fall under another count, such as search. Its numbers say nothing about this one.
        boolean ownCount = count.resource.equals(headers.getOrDefault("x-ratelimit-resource", count.resource));
        if (!(ProviderReply.classify(answer, now()) instanceof ProviderReply.Throttled throttled)) {
            // An answer to a credential that GitHub does not accept says nothing about its limits either.
            if (answer.status() >= 500 || answer.status() == 401) return null;
            limits.accepted(credential, askedAt);
            if (ownCount) limits.observed(credential + count.resource, snapshot(headers, null));
            return null;
        }
        received.increment();
        boolean spent = "0".equals(headers.get("x-ratelimit-remaining"));
        if (!spent && !headers.containsKey("retry-after")) {
            return new ProviderReply.ThrottleException(limits.refusedWithoutTime(credential, askedAt));
        }
        limits.observed(
                spent && ownCount ? credential + count.resource : credential, snapshot(headers, throttled.until()));
        return new ProviderReply.ThrottleException(throttled.until());
    }

    /** As {@link #answered}, for a call that GitHub accepted. */
    public void accepted(String credential, Count count, Instant askedAt, HttpHeaders headers) {
        var answer = new ProviderReply.Signal(200, ProviderReply.headersOf(headers), List.of(), null, null);
        answered(credential, count, askedAt, answer);
    }

    /**
     * What is known of one count, with the later wait of the count and of its whole credential. Empty when GitHub has
     * answered no such call since this server started.
     */
    public Optional<RateLimitSnapshot> latest(String credential, Count count) {
        var own = limits.latest((credential + count.resource)::equals);
        var whole = limits.latest(credential::equals);
        if (own.isEmpty() || whole.isEmpty()) return own.or(() -> whole);
        Instant until = own.get().throttledUntil();
        Instant wholeUntil = whole.get().throttledUntil();
        if (wholeUntil == null || (until != null && until.isAfter(wholeUntil))) return own;
        return own.map(last ->
                new RateLimitSnapshot(last.limit(), last.remaining(), last.resetAt(), last.observedAt(), wholeUntil));
    }

    private RateLimitSnapshot snapshot(Map<String, String> headers, @Nullable Instant until) {
        String reset = headers.get("x-ratelimit-reset");
        return new RateLimitSnapshot(
                count(headers, "x-ratelimit-limit"),
                count(headers, "x-ratelimit-remaining"),
                reset != null && reset.matches("[0-9]{1,10}") ? Instant.ofEpochSecond(Long.parseLong(reset)) : null,
                now(),
                until);
    }

    private static @Nullable Integer count(Map<String, String> headers, String name) {
        String value = headers.get(name);
        return value != null && value.matches("[0-9]{1,9}") ? Integer.valueOf(value) : null;
    }
}
