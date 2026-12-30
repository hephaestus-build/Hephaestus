package de.tum.cit.aet.hephaestus.connections.integrations.outline.client;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineComments;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.integrations.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineSourceReader;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The client of the application in front of a scripted Outline. */
public final class OutlineClientFixture {
    private OutlineClientFixture() {}

    public static Access access(long workspace, String team, String url, ConnectionFencingToken token) {
        var connection =
                new Connection(workspace, token.connectionId(), token.kind().path(), team);
        return new Access(
                new Connection.Grant(connection, token.lifecycleGeneration(), token.credentialGeneration()), team, url);
    }

    public static Server server(
            long id,
            long workspace,
            boolean active,
            @Nullable String url,
            @Nullable String origin,
            @Nullable String team) {
        return new Server(new Connection(workspace, id, "outline", team), active, url, origin, null);
    }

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
    public static OutlineContent content(OutlineConnectionResolver connections, OutlineApiClient client) {
        return new GrantedOutlineContent(connections, client);
    }

    /** The comments as Delivery calls them, with this key for every grant. */
    public static OutlineComments comments(String key, OutlineApiClient client) {
        var keys = mock(OutlineKeys.class);
        lenient().when(keys.keyOf(any())).thenReturn(Optional.of(new BearerToken(key, null)));
        return new GrantedOutlineComments(keys, client);
    }

    public static Outline sources(OutlineConnectionResolver resolver) {
        return new OutlineSourceReader(mock(StoredConnectionQuery.class), Optional.of(resolver), Optional.empty());
    }

    /** The active connection that this grant names. */
    public static StoredConnection connection(Access grant) {
        return new StoredConnection(
                grant.workspaceId(),
                ConnectionFencingToken.from(grant.grant()),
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
