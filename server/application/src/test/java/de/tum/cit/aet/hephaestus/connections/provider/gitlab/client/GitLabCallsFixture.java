package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import java.time.Clock;
import java.util.Optional;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;

/** The client of the application over a GitLab that the test answers for. */
public final class GitLabCallsFixture {
    private GitLabCallsFixture() {}

    public static GitLabCalls answeredBy(SourceCredentials connections, ExchangeFunction gitlab) {
        return over(connections, () -> WebClient.builder().exchangeFunction(gitlab));
    }

    /** One workspace has an active connection, and it stays. */
    public static GitLabCalls answeredBy(long workspaceId, String serverUrl, String token, ExchangeFunction gitlab) {
        return answeredBy(connected(workspaceId, serverUrl, token), gitlab);
    }

    public static GitLabCalls over(SourceCredentials connections, GitLabWebClients webClients) {
        return calls(connections, mock(ConnectionProblemRecorder.class), Clock.systemUTC(), webClients);
    }

    static GitLabCalls calls(
            SourceCredentials connections,
            ConnectionProblemRecorder problems,
            Clock clock,
            GitLabWebClients webClients) {
        return new GitLabRestCalls(
                connections,
                problems,
                mock(ScmServerEndpointPolicy.class),
                new GitLabLimits(new ProviderLimits(clock), clock),
                ProviderReadsFixture.withoutWaits(),
                webClients);
    }

    public static SourceCredentials connected(long workspaceId, String serverUrl, String token) {
        var connections = mock(SourceCredentials.class);
        lenient().when(connections.withToken(workspaceId)).thenReturn(Optional.of(access(serverUrl, token)));
        return connections;
    }

    /** Each workspace has the same connection. */
    public static SourceCredentials connectedEverywhere(String serverUrl, String token) {
        var connections = mock(SourceCredentials.class);
        lenient().when(connections.withToken(anyLong())).thenReturn(Optional.of(access(serverUrl, token)));
        return connections;
    }

    private static SourceAccess access(String serverUrl, String token) {
        return new SourceAccess(SourceConnectionFixtures.gitLab(5L, 41L, serverUrl), new BearerToken(token, null));
    }
}
