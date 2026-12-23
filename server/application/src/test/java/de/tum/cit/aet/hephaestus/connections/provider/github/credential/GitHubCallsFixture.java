package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubLimits;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.Optional;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/** The client of the application over a GitHub that the test answers for. */
public final class GitHubCallsFixture {
    /** For a test that sends whole documents and reads plain values. */
    static final GitHubGraphQlModel NO_MODEL = new GitHubGraphQlModel() {
        @Override
        public DocumentSource documents() {
            return name -> Mono.error(new IllegalStateException("This test has no document " + name));
        }

        @Override
        public JsonMapper mapper() {
            return JsonMapper.builder().build();
        }
    };

    private GitHubCallsFixture() {}

    /** Each workspace has a connection with {@code token}, and so has each installation. */
    public static GitHubCalls over(WebClient.Builder github, String token) {
        return over(github, token, NO_MODEL, new SimpleMeterRegistry(), Clock.systemUTC());
    }

    /** As {@link #over(WebClient.Builder, String)}, but {@code tokens} answers for each installation. */
    public static GitHubCalls over(WebClient.Builder github, String token, GitHubAppTokenService tokens) {
        return over(github, token, tokens, NO_MODEL, limits(Clock.systemUTC()));
    }

    /** As {@link #over(WebClient.Builder, String)}, with the documents, the counts and the time of the test. */
    public static GitHubCalls over(
            WebClient.Builder github, String token, GitHubGraphQlModel model, MeterRegistry metrics, Clock clock) {
        var tokens = mock(GitHubAppTokenService.class);
        lenient().when(tokens.installationToken(anyLong())).thenReturn(token);
        return over(github, token, tokens, model, new GitHubLimits(new ProviderLimits(clock), metrics, clock));
    }

    private static GitHubCalls over(
            WebClient.Builder github,
            String token,
            GitHubAppTokenService tokens,
            GitHubGraphQlModel model,
            GitHubLimits limits) {
        var connections = mock(SourceCredentials.class);
        lenient()
                .when(connections.withToken(anyLong()))
                .thenReturn(Optional.of(new SourceAccess(
                        SourceConnectionFixtures.token(IntegrationKind.GITHUB, 10L, "https://github.com"),
                        new BearerToken(token, null))));
        return over(
                github,
                new GitHubCredentials(connections, tokens, mock(ConnectionProblemRecorder.class)),
                model,
                limits);
    }

    static GitHubCalls over(
            WebClient.Builder github, GitHubCredentials credentials, GitHubGraphQlModel model, GitHubLimits limits) {
        var reads = ProviderReadsFixture.withoutWaits();
        var graphQl =
                new GitHubGraphQlClients(credentials, limits, reads, new GraphQlMutations(), model, github.clone());
        return new GitHubRestCalls(credentials, limits, reads, graphQl, github.clone());
    }

    static GitHubLimits limits(Clock clock) {
        return new GitHubLimits(new ProviderLimits(clock), new SimpleMeterRegistry(), clock);
    }
}
