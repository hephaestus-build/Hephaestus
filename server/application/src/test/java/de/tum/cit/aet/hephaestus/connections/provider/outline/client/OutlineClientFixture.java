package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletionCheck;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The client of the application in front of a scripted Outline. */
public final class OutlineClientFixture {
    private OutlineClientFixture() {}

    public static OutlineApiClient client(ExchangeFunction outline, String... allowedOrigins) {
        return client(outline, Clock.systemUTC(), allowedOrigins);
    }

    public static OutlineApiClient client(ExchangeFunction outline, Clock clock, String... allowedOrigins) {
        return new OutlineApiClient(
                ProviderReadsFixture.withoutWaits(),
                limits(clock),
                WebClient.builder().exchangeFunction(outline).build(),
                new OutlineOriginPolicy(Set.of(allowedOrigins)));
    }

    /** What Work reads with: the real key and grant handling in front of {@code client}. */
    public static OutlineContentClient content(OutlineConnectionResolver connections, OutlineApiClient client) {
        return new GrantedOutlineContent(connections, connections, client, limits(Clock.systemUTC()));
    }

    /** What Work asks about an absent item, like {@link #content}. */
    public static OutlineDeletionCheck deletionCheck(OutlineConnectionResolver connections, OutlineApiClient client) {
        return new GrantedOutlineContent(connections, connections, client, limits(Clock.systemUTC()));
    }

    /** The active connection that this grant names. */
    public static StoredConnection connection(Grant grant) {
        return new StoredConnection(
                grant.workspaceId(),
                grant.connection(),
                true,
                new OutlineConfig(grant.serverUrl(), grant.teamId()),
                true,
                null);
    }

    static WebClientResponseException.TooManyRequests refusal(String retryAfter, String limit) {
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, retryAfter);
        headers.set("RateLimit-Limit", limit);
        headers.set("RateLimit-Remaining", "0");
        return (WebClientResponseException.TooManyRequests)
                WebClientResponseException.create(429, "", headers, new byte[0], null);
    }

    static OutlineLimits limits(Clock clock) {
        return new OutlineLimits(new ProviderLimits(clock), new SimpleMeterRegistry(), clock);
    }
}
