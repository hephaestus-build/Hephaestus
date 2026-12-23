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
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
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
    private static final String REMAINING = "RateLimit-Remaining";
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
        return refused(names, askedAt, headers, throttled.until(), true);
    }

    /**
     * As {@link #limited}, for a GraphQL answer. GitLab names the limit of one operation only in the errors, and the
     * headers beside them can show that the general limit has calls left.
     */
    ProviderReply.@Nullable ThrottleException limitedInBody(
            Names names, Instant askedAt, ClientGraphQlResponse answer, ProviderReply.Exchange exchange) {
        var headers = new HttpHeaders();
        exchange.headers().forEach(headers::set);
        if (!(ProviderReply.classify(ProviderReply.graphQlSignal(answer, exchange, error -> false), now())
                instanceof ProviderReply.Throttled throttled)) {
            answered(names, askedAt, headers);
            return null;
        }
        boolean headersNameIt = exchange.status() == 429 || "0".equals(headers.getFirst(REMAINING));
        return refused(names, askedAt, headers, throttled.until(), headersNameIt);
    }

    private ProviderReply.ThrottleException refused(
            Names names, Instant askedAt, HttpHeaders headers, Instant until, boolean headersNameIt) {
        boolean general = headersNameIt && headers.getFirst(LIMIT) != null;
        String limit = general ? names.general() : names.address();
        boolean timed =
                headers.getFirst(HttpHeaders.RETRY_AFTER) != null || (headersNameIt && headers.getFirst(RESET) != null);
        if (!timed) return new ProviderReply.ThrottleException(limits.refusedWithoutTime(limit, askedAt));
        limits.observed(
                limit, general ? snapshot(headers, until) : new RateLimitSnapshot(null, null, null, now(), until));
        return new ProviderReply.ThrottleException(until);
    }

    /** What GitLab last said about the calls with a token: the count, and the latest wait, also of one address. */
    Optional<RateLimitSnapshot> of(String serverUrl, @Nullable String token) {
        String caller = names(serverUrl, token, "", "").general();
        var count = limits.latest(caller::equals);
        var last = limits.latest(name -> name.startsWith(caller));
        if (count.isEmpty() || last.isEmpty() || last.get().throttledUntil() == null) return count.or(() -> last);
        return count.map(known -> new RateLimitSnapshot(
                known.limit(),
                known.remaining(),
                known.resetAt(),
                last.get().observedAt(),
                last.get().throttledUntil()));
    }

    private RateLimitSnapshot snapshot(HttpHeaders headers, @Nullable Instant until) {
        String reset = headers.getFirst(RESET);
        return new RateLimitSnapshot(
                count(headers, LIMIT),
                count(headers, REMAINING),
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
