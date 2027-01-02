package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubLimits.Count;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Only the GitHub adapter holds a token, so only this class takes one. Every other module names whose access it uses. */
@Component
public class GitHubClient implements GitHubCalls {
    private final GitHubCredentials credentials;
    private final GitHubLimits limits;
    private final GitHubRest rest;
    private final GitHubGraphQlClients graphQl;
    private final PublicDataProperties publicData;

    GitHubClient(
            GitHubCredentials credentials,
            GitHubLimits limits,
            GitHubRest rest,
            GitHubGraphQlClients graphQl,
            PublicDataProperties publicData) {
        this.credentials = credentials;
        this.limits = limits;
        this.rest = rest;
        this.graphQl = graphQl;
        this.publicData = publicData;
    }

    @Override
    public Access ofWorkspace(long workspaceId) {
        return ofWorkspace(workspaceId, ConnectionPurpose.WORK);
    }

    @Override
    public Access ofWorkspace(long workspaceId, ConnectionPurpose purpose) {
        return access(credentials.ofWorkspace(workspaceId, purpose));
    }

    @Override
    public Access ofWorkspace(long workspaceId, long connectionId, ConnectionPurpose purpose) {
        return access(credentials.ofWorkspace(workspaceId, connectionId, purpose));
    }

    @Override
    public Access ofWorkspace(long workspaceId, ConnectionFencingToken connection, ConnectionPurpose purpose) {
        return access(credentials.ofWorkspace(workspaceId, connection, purpose));
    }

    @Override
    public Access afterRestore(long workspaceId, ConnectionFencingToken connection) {
        return access(credentials.afterRestore(workspaceId, connection));
    }

    @Override
    public Optional<RateLimitSnapshot> limitOf(long workspaceId, long connectionId) {
        return credentials.limitOf(workspaceId, connectionId).flatMap(limit -> limits.latest(limit, Count.GRAPHQL));
    }

    @Override
    public Optional<RateLimitSnapshot> limitOf(long workspaceId) {
        return credentials.limitOf(workspaceId).flatMap(limit -> limits.latest(limit, Count.GRAPHQL));
    }

    @Override
    public Access ofInstallation(long installationId) {
        return access(credentials.ofInstallation(installationId));
    }

    @Override
    public Optional<Access> ofThisServer() {
        String token = publicData.token();
        return token == null || token.isBlank() ? Optional.empty() : Optional.of(ofToken(token));
    }

    /** A token that is no stored credential of a connection. If GitHub refuses it, no connection hears of it. */
    public Access ofToken(String token) {
        return access(credentials.ofToken(token));
    }

    private Access access(Function<Duration, GitHubCredential> credential) {
        var calls = rest.as(credential, credentials::refused);
        return new Access() {
            @Override
            public HttpGraphQlClient graphQl(Duration longest) {
                return graphQl.bound(longest, credential, null, null).client();
            }

            @Override
            public HttpGraphQlClient graphQl(Duration longest, ProviderWriteGuard guard) {
                return graphQl.bound(longest, credential, guard, null).client();
            }

            @Override
            public HttpGraphQlClient graphQlAnswers(Duration longest, Consumer<ProviderReply.Exchange> seen) {
                return graphQl.bound(longest, credential, null, seen).client();
            }

            @Override
            public <T> ResponseEntity<T> readAs(
                    String accept, Duration longest, Class<T> body, String uri, Object... variables) {
                return calls.readAs(accept, longest, body, uri, variables);
            }

            @Override
            public <T> ResponseEntity<T> send(
                    Duration longest,
                    ProviderWriteGuard guard,
                    String operation,
                    HttpMethod method,
                    @Nullable Object payload,
                    Class<T> body,
                    String uri,
                    Object... variables) {
                return calls.send(longest, guard, operation, method, payload, body, uri, variables);
            }
        };
    }
}
