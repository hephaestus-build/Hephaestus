package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRestApi;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * The client of the application over a GitHub that the test answers for.
 *
 * <p>The test answers through a filter, not with a builder or an exchange function of its own. An exchange function
 * replaces the codecs of the client, so the test would read an answer with another mapper than the application.
 */
public final class GitHubCallsFixture {
    /** For a test that sends whole documents and reads plain values. */
    static final GitHubGraphQlModel NO_MODEL = new GitHubGraphQlModel() {
        @Override
        public DocumentSource documents() {
            return name -> Mono.error(new IllegalStateException("This test has no document " + name));
        }

        @Override
        public JsonMapper mapper() {
            return GitHubGraphQlTestMapper.create();
        }
    };

    private GitHubCallsFixture() {}

    /** Keep the document check and decoding when the test supplies the GraphQL transport. */
    public static GitHubContent content(GitHubGraphQlModel model, HttpGraphQlClient client) {
        var clients = mock(GitHubGraphQlClients.class);
        var keys = mock(GitHubCredentials.class);
        lenient().when(keys.granted(any())).thenReturn(left -> {
            throw new AssertionError();
        });
        lenient()
                .when(clients.bound(any(), any(), isNull(), isNull()))
                .thenReturn(new GitHubGraphQlClients.Bound(client, "test"));
        return new GrantedGitHubContent(
                model, clients, keys, mock(GitHubLimits.class), Duration.ofSeconds(30), Duration.ofSeconds(60));
    }

    /** The client knows only GitHub's own address, so this sends its requests to the server at {@code standIn}. */
    public static ExchangeFilterFunction answeredBy(String standIn) {
        return answeredBy(standIn, GitHubRestApi.BASE_URL);
    }

    /** The exchange of a code at GitHub's website, answered by the server at {@code standIn}. */
    public static GitHubUserTokens userTokens(GitHubProperties properties, String standIn) {
        return new GitHubUserTokens(properties, client(answeredBy(standIn, "https://github.com")));
    }

    private static ExchangeFilterFunction answeredBy(String standIn, String address) {
        return (request, next) -> next.exchange(ClientRequest.from(request)
                .url(URI.create(request.url().toString().replace(address + "/", standIn)))
                .build());
    }

    static WebClient.Builder client(ExchangeFilterFunction github) {
        return WebClient.builder().filter(github);
    }

    /** Each workspace has a connection with {@code token}, and so has each installation. */
    public static GitHubClient over(ExchangeFilterFunction github, String token) {
        return over(github, token, NO_MODEL, new SimpleMeterRegistry(), Clock.systemUTC());
    }

    /** The access of {@code token} through the client of a started application, for a test of another module. */
    public static GitHubCalls.Access ofToken(GitHubCalls client, String token) {
        return ((GitHubClient) client).ofToken(token);
    }

    /** No workspace asks. The configuration of the server names {@code token} for public data. */
    public static GitHubClient ofServerWith(@Nullable String token, ExchangeFilterFunction github) {
        var none = new GitHubCredentials(
                mock(StoredCredentials.class), mock(InstallationTokens.class), mock(ConnectionProblemRecorder.class));
        return over(github, none, NO_MODEL, limits(Clock.systemUTC()), new PublicDataProperties(token));
    }

    /** As {@link #over(ExchangeFilterFunction, String)}, but {@code tokens} answers for each installation. */
    public static GitHubClient over(ExchangeFilterFunction github, String token, InstallationTokens tokens) {
        return over(github, token, tokens, NO_MODEL, limits(Clock.systemUTC()), 10L);
    }

    /** As {@link #over(ExchangeFilterFunction, String)}, with the documents, the counts and the time of the test. */
    public static GitHubClient over(
            ExchangeFilterFunction github, String token, GitHubGraphQlModel model, MeterRegistry metrics, Clock clock) {
        return over(github, token, model, metrics, clock, 10L);
    }

    /** The transport answers for this fixture's source, including nested reads on the same connection. */
    public static GitHubClient over(
            ExchangeFilterFunction github,
            String token,
            GitHubGraphQlModel model,
            MeterRegistry metrics,
            Clock clock,
            long connectionId) {
        var tokens = mock(InstallationTokens.class);
        lenient().when(tokens.installationToken(anyLong(), any())).thenReturn(token);
        return over(
                github,
                token,
                tokens,
                model,
                new GitHubLimits(new ProviderLimits(clock), metrics, clock),
                connectionId);
    }

    /** A real granted read with the test's transport, clock and source rows. */
    public static GitHubContent content(
            ExchangeFilterFunction github,
            StoredCredentials connections,
            GitHubGraphQlModel model,
            MeterRegistry metrics,
            Clock clock,
            Duration timeout) {
        var limits = new GitHubLimits(new ProviderLimits(clock), metrics, clock);
        var keys = new GitHubCredentials(
                connections, mock(InstallationTokens.class), mock(ConnectionProblemRecorder.class));
        var clients = new GitHubGraphQlClients(
                keys, limits, ProviderReadsFixture.withoutWaits(), new GraphQlMutations(), model, client(github));
        return new GrantedGitHubContent(model, clients, keys, limits, timeout, timeout);
    }

    private static GitHubClient over(
            ExchangeFilterFunction github,
            String token,
            InstallationTokens tokens,
            GitHubGraphQlModel model,
            GitHubLimits limits,
            long connectionId) {
        var connections = new ConnectedWorkspaces()
                .connectEverywhere(
                        ActiveConnectionFixtures.token(IntegrationKind.GITHUB, connectionId, "https://github.com"),
                        token);
        return over(
                github,
                new GitHubCredentials(connections, tokens, mock(ConnectionProblemRecorder.class)),
                model,
                limits);
    }

    /** The credentials of the test, and who hears of a refusal. */
    public static GitHubClient over(
            ExchangeFilterFunction github,
            StoredCredentials connections,
            InstallationTokens tokens,
            ConnectionProblemRecorder problems) {
        return over(github, new GitHubCredentials(connections, tokens, problems), NO_MODEL, limits(Clock.systemUTC()));
    }

    static GitHubClient over(
            ExchangeFilterFunction github,
            GitHubCredentials credentials,
            GitHubGraphQlModel model,
            GitHubLimits limits) {
        return over(github, credentials, model, limits, new PublicDataProperties(null));
    }

    private static GitHubClient over(
            ExchangeFilterFunction github,
            GitHubCredentials credentials,
            GitHubGraphQlModel model,
            GitHubLimits limits,
            PublicDataProperties publicData) {
        var reads = ProviderReadsFixture.withoutWaits();
        var graphQl =
                new GitHubGraphQlClients(credentials, limits, reads, new GraphQlMutations(), model, client(github));
        return new GitHubClient(
                credentials, limits, new GitHubRest(limits, reads, client(github)), graphQl, publicData);
    }

    static GitHubLimits limits(Clock clock) {
        return new GitHubLimits(new ProviderLimits(clock), new SimpleMeterRegistry(), clock);
    }
}
