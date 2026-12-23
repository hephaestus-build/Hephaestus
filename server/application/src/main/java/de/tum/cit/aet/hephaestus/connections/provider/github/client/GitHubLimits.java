package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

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
    private static final String CORE = "core";

    private final ProviderLimits limits;
    private final Counter received;
    private final Clock clock;

    public GitHubLimits(ProviderLimits limits, MeterRegistry meters, Clock clock) {
        this.limits = limits;
        this.received = meters.counter(GitHubConnectionMetricNames.LIMITS);
        this.clock = ControlledClock.operationalClock(clock);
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

    /** @throws ProviderReply.ThrottleException while a REST call with this credential must wait */
    public void checkRest(String credential) {
        limits.check(credential);
        limits.check(credential + CORE);
    }

    /** GitHub answered a REST call that began at {@code askedAt}. */
    public void answered(String credential, Instant askedAt, HttpHeaders headers) {
        limits.accepted(credential, askedAt);
        if (isCore(headers)) limits.observed(credential + CORE, snapshot(headers, null));
    }

    /** The wait that GitHub asks for, or null if it refused the REST call for another reason. */
    public ProviderReply.@Nullable ThrottleException limited(
            String credential, Instant askedAt, WebClientResponseException refusal) {
        HttpHeaders headers = refusal.getHeaders();
        if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), now())
                instanceof ProviderReply.Throttled throttled)) {
            // An answer to a credential that GitHub does not accept says nothing about its limits.
            if (refusal.getStatusCode().is4xxClientError()
                    && !(refusal instanceof WebClientResponseException.Unauthorized)) {
                answered(credential, askedAt, headers);
            }
            return null;
        }
        received.increment();
        boolean spent = "0".equals(headers.getFirst("x-ratelimit-remaining"));
        if (!spent && headers.getFirst(HttpHeaders.RETRY_AFTER) == null) {
            return new ProviderReply.ThrottleException(limits.refusedWithoutTime(credential, askedAt));
        }
        limits.observed(
                spent && isCore(headers) ? credential + CORE : credential, snapshot(headers, throttled.until()));
        return new ProviderReply.ThrottleException(throttled.until());
    }

    /** A REST call can fall under another count, such as {@code search}. Its numbers say nothing about {@code core}. */
    private static boolean isCore(HttpHeaders headers) {
        String resource = headers.getFirst("x-ratelimit-resource");
        return resource == null || resource.equals(CORE);
    }

    private RateLimitSnapshot snapshot(HttpHeaders headers, @Nullable Instant until) {
        String reset = headers.getFirst("x-ratelimit-reset");
        return new RateLimitSnapshot(
                count(headers, "x-ratelimit-limit"),
                count(headers, "x-ratelimit-remaining"),
                reset != null && reset.matches("[0-9]{1,10}") ? Instant.ofEpochSecond(Long.parseLong(reset)) : null,
                now(),
                until);
    }

    private static @Nullable Integer count(HttpHeaders headers, String name) {
        String value = headers.getFirst(name);
        return value != null && value.matches("[0-9]{1,9}") ? Integer.valueOf(value) : null;
    }
}
