package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGraphQlModel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlDocuments;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;

/** The client of the application over a GitLab that the test answers for. */
public final class GitLabCallsFixture {
    /** The documents that the application gives to the client. */
    private static final GitLabGraphQlModel MODEL = new GitLabGraphQlDocuments();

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
                MODEL,
                meters,
                webClients);
    }

    /** As {@code calls}, but each access of it takes its GraphQL clients from {@code graphQl}, which the test stubs. */
    public static GitLabCalls withGraphQlOf(GitLabCalls.Access graphQl, GitLabCalls calls) {
        return mock(GitLabCalls.class, withSettings().stubOnly().defaultAnswer(call -> {
            Object given = delegatesTo(calls).answer(call);
            return given instanceof GitLabCalls.Access access ? withGraphQlOf(graphQl, access) : given;
        }));
    }

    /** As {@link #withGraphQlOf(GitLabCalls.Access, GitLabCalls)}, for one access. */
    public static GitLabCalls.Access withGraphQlOf(GitLabCalls.Access graphQl, GitLabCalls.Access access) {
        return mock(GitLabCalls.Access.class, withSettings().stubOnly().defaultAnswer(call -> {
            boolean asksGraphQl = call.getMethod().getName().equals("graphQl");
            return delegatesTo(asksGraphQl ? graphQl : access).answer(call);
        }));
    }

    /** The same access, but the test says which GitLab account owns its token. GitLab is not asked. */
    public static GitLabCalls.Access ownedBy(long account, GitLabCalls.Access access) {
        return mock(GitLabCalls.Access.class, withSettings().stubOnly().defaultAnswer(call -> {
            boolean asksOwner =
                    call.getMethod().getName().equals("read") && call.getArgument(1) == GitLabTransport.Account.class;
            return asksOwner
                    ? ResponseEntity.ok(new GitLabTransport.Account(account))
                    : delegatesTo(access).answer(call);
        }));
    }

    public static ConnectedWorkspaces connected(long workspaceId, String serverUrl, String token) {
        var connections = new ConnectedWorkspaces();
        connections.connect(workspaceId, ActiveConnectionFixtures.gitLab(5L, 41L, serverUrl), token);
        return connections;
    }

    /** Each workspace has the same connection. */
    public static ConnectedWorkspaces connectedEverywhere(String serverUrl, String token) {
        return new ConnectedWorkspaces().connectEverywhere(ActiveConnectionFixtures.gitLab(5L, 41L, serverUrl), token);
    }
}
