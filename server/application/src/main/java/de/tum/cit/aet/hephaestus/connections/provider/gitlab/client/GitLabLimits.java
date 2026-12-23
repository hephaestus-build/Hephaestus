package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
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
 * The names of GitLab's limits, and what an answer says about one.
 *
 * <p>GitLab has two kinds. The general limit counts every call with a token, and its answers carry
 * {@code RateLimit-Limit}. A limit of one address counts the calls to it alone, and its refusal has no such header. So
 * the first holds the whole token, and the second holds only the address.
 */
@Component
class GitLabLimits {
    private static final String LIMIT = "RateLimit-Limit";
    private static final String RESET = "RateLimit-Reset";

    /** The two names that a call falls under. */
    record Names(String general, String address) {}

    private final ProviderLimits limits;
    private final Clock clock;

    GitLabLimits(ProviderLimits limits, Clock clock) {
        this.limits = limits;
        this.clock = ControlledClock.operationalClock(clock);
    }

    /** The token itself must not be in a name, because names reach logs and the status page. */
    static Names names(String serverUrl, @Nullable String token, String method, String uriTemplate) {
        // Ends with a space, so that no name is the beginning of another one.
        String caller = serverUrl + " " + (token == null ? "no token" : "token " + sha256(token)) + " ";
        int query = uriTemplate.indexOf('?');
        return new Names(caller, caller + method + " " + (query < 0 ? uriTemplate : uriTemplate.substring(0, query)));
    }

    Instant now() {
        return clock.instant();
    }

    /** @throws ProviderReply.ThrottleException while the call must wait */
    void check(Names names) {
        limits.check(names.general());
        limits.check(names.address());
    }

    /** GitLab answered a call that began at {@code askedAt}. */
    void answered(Names names, Instant askedAt, HttpHeaders headers) {
        limits.accepted(names.general(), askedAt);
        limits.accepted(names.address(), askedAt);
        if (headers.getFirst(LIMIT) != null) limits.observed(names.general(), snapshot(headers, null));
    }

    /** The wait that GitLab asks for, or null if it refused the call for another reason. */
    ProviderReply.@Nullable ThrottleException limited(
            Names names, Instant askedAt, WebClientResponseException refusal) {
        HttpHeaders headers = refusal.getHeaders();
        if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), now())
                instanceof ProviderReply.Throttled throttled)) {
            if (refusal.getStatusCode().is4xxClientError()) answered(names, askedAt, headers);
            return null;
        }
        String limit = headers.getFirst(LIMIT) == null ? names.address() : names.general();
        if (headers.getFirst(HttpHeaders.RETRY_AFTER) == null && headers.getFirst(RESET) == null) {
            return new ProviderReply.ThrottleException(limits.refusedWithoutTime(limit, askedAt));
        }
        limits.observed(limit, snapshot(headers, throttled.until()));
        return new ProviderReply.ThrottleException(throttled.until());
    }

    private RateLimitSnapshot snapshot(HttpHeaders headers, @Nullable Instant until) {
        String reset = headers.getFirst(RESET);
        return new RateLimitSnapshot(
                count(headers, LIMIT),
                count(headers, "RateLimit-Remaining"),
                reset != null && reset.matches("[0-9]{1,10}") ? Instant.ofEpochSecond(Long.parseLong(reset)) : null,
                now(),
                until);
    }

    private static @Nullable Integer count(HttpHeaders headers, String name) {
        String value = headers.getFirst(name);
        return value != null && value.matches("[0-9]{1,9}") ? Integer.valueOf(value) : null;
    }

    private static String sha256(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
