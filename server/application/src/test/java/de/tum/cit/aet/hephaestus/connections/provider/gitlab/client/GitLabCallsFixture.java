package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** The client of the application over a GitLab that the test answers for. */
public final class GitLabCallsFixture {
    /** For a test that writes its query out. */
    public static final DocumentSource NO_DOCUMENTS =
            name -> Mono.error(new IllegalStateException("The test has no document " + name));

    private GitLabCallsFixture() {}

    public static GitLabClient answeredBy(StoredCredentials connections, ExchangeFunction gitlab) {
        return over(connections, () -> WebClient.builder().exchangeFunction(gitlab));
    }

    /** One workspace has an active connection, and it stays. */
    public static GitLabClient answeredBy(long workspaceId, String serverUrl, String token, ExchangeFunction gitlab) {
        return answeredBy(connected(workspaceId, serverUrl, token), gitlab);
    }

    /** The mocked {@code application} calls GitLab for this workspace as the client of the application does. */
    public static void answer(
            GitLabCalls application, StoredCredentials connections, long workspaceId, ExchangeFunction gitlab) {
        when(application.ofWorkspace(workspaceId))
                .thenAnswer(call -> answeredBy(connections, gitlab).ofWorkspace(workspaceId));
    }

    public static GitLabClient over(StoredCredentials connections, GitLabWebClients webClients) {
        return over(connections, mock(ConnectionProblemRecorder.class), webClients);
    }

    public static GitLabClient over(
            StoredCredentials connections, ConnectionProblemRecorder problems, GitLabWebClients webClients) {
        return calls(connections, problems, Clock.systemUTC(), new SimpleMeterRegistry(), webClients);
    }

    static GitLabClient calls(
            StoredCredentials connections,
            ConnectionProblemRecorder problems,
            Clock clock,
            MeterRegistry meters,
            GitLabWebClients webClients) {
        return new GitLabClient(
                connections,
                problems,
                mock(ScmServerEndpointPolicy.class),
                new GitLabLimits(new ProviderLimits(clock), clock),
                ProviderReadsFixture.withoutWaits(),
                new GraphQlMutations(),
                meters,
                webClients);
    }

    public static ConnectedWorkspaces connected(long workspaceId, String serverUrl, String token) {
        var connections = new ConnectedWorkspaces();
        connections.connect(workspaceId, SourceConnectionFixtures.gitLab(5L, 41L, serverUrl), token);
        return connections;
    }

    /** Each workspace has the same connection. */
    public static ConnectedWorkspaces connectedEverywhere(String serverUrl, String token) {
        return new ConnectedWorkspaces().connectEverywhere(SourceConnectionFixtures.gitLab(5L, 41L, serverUrl), token);
    }
}
