package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityStop.CredentialLost;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityStop.Pause;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CredentialGeneration;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestResponses;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitHubCommitActorReaderTest extends BaseUnitTest {

    @Mock
    private GitHubGraphQlClientProvider graphQlClientProvider;

    private GitHubCommitActorReader reader;

    @BeforeEach
    void setUp() {
        reader = new GitHubCommitActorReader(graphQlClientProvider);
    }

    private final ConnectionFencingToken connection = gitHubApp(1L, 1L).fencingToken();

    private static final String SHA = "a".repeat(40);

    private Map<String, List<GitHubCommitActorReader.CommitActor>> read(
            Map<String, Object> commit, List<ResponseError> errors) {
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var field = mock(ClientResponseField.class);
        when(graphQlClientProvider.forConnection(eq(1L), eq(connection), any(), any()))
                .thenReturn(client);
        when(client.document(anyString())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(errors);
        lenient().when(response.field("repository.commit0")).thenReturn(field);
        lenient().doReturn(commit).when(field).getValue();
        return reader.fetchCommitActors("owner/repo", 1L, connection, List.of(SHA))
                .bySha();
    }

    private static Map<String, Object> actor(String email, Map<String, Object> rest) {
        Map<String, Object> actor = new HashMap<>(rest);
        actor.put("email", email);
        return actor;
    }

    private static Map<String, Object> noUser() {
        Map<String, Object> rest = new HashMap<>();
        rest.put("user", null);
        return rest;
    }

    @Test
    void shouldReadAnExplicitNullUserAsAnAnswerAndTheCoAuthorsToo() {
        var actors = read(
                Map.of(
                        "author",
                        actor("a@example.com", noUser()),
                        "authors",
                        Map.of(
                                "nodes",
                                List.of(actor(
                                        "b@example.com", Map.of("user", Map.of("login", "b", "databaseId", 2)))))),
                List.of());

        assertThat(actors.get(SHA)).hasSize(2);
        assertThat(Objects.requireNonNull(actors.get(SHA)).get(0).answered()).isTrue();
        assertThat(Objects.requireNonNull(actors.get(SHA)).get(0).user()).isNull();
        assertThat(Objects.requireNonNull(
                                Objects.requireNonNull(actors.get(SHA)).get(1).user())
                        .getDatabaseId())
                .isEqualTo(2L);
    }

    @Test
    void shouldNotReadAMissingUserAsAnAnswer() {
        var actors = read(Map.of("author", actor("a@example.com", Map.of())), List.of());

        assertThat(Objects.requireNonNull(actors.get(SHA)).getFirst().answered())
                .isFalse();
    }

    @Test
    void shouldNotReadAUserWithoutAnAccountIdAsAnAnswer() {
        var actors = read(Map.of("author", actor("a@example.com", Map.of("user", Map.of("login", "a")))), List.of());

        assertThat(Objects.requireNonNull(actors.get(SHA)).getFirst().answered())
                .isFalse();
    }

    private GitHubCommitActorReader.CommitActors readBody(String body, List<String> shas) {
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(graphQlClientProvider.forConnection(eq(1L), eq(connection), any(), any()))
                .thenReturn(client);
        when(client.document(anyString())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(GitHubGraphQlTestResponses.decode(body)));
        return reader.fetchCommitActors("owner/repo", 1L, connection, shas);
    }

    @Test
    void shouldReadANullUserInTheAnswerOfGitHubAsAnEmailWithoutAnAccount() {
        var actors = readBody("""
                {"data":{"repository":{
                  "commit0":{"author":{"email":"a@example.com","user":null},"committer":null,"authors":{"nodes":[]}}}}}
                """, List.of(SHA));

        var nobody = Objects.requireNonNull(actors.bySha().get(SHA)).getFirst();
        assertThat(nobody.answered()).isTrue();
        assertThat(nobody.user()).isNull();
    }

    @Test
    void shouldAnswerTheOtherCommitsWhenOneCommitsAliasCarriesAnError() {
        String other = "b".repeat(40);
        // GitHub could not read the first commit's user: its field is null, and its error names its alias.
        var actors = readBody("""
                {"data":{"repository":{
                  "commit0":{"author":{"email":"a@example.com","user":null},"committer":null,"authors":{"nodes":[]}},
                  "commit1":{"author":{"email":"b@example.com","user":{"login":"b","databaseId":2}},
                             "committer":null,"authors":{"nodes":[]}}}},
                 "errors":[{"message":"Something went wrong","path":["repository","commit0","author","user"]}]}
                """, List.of(SHA, other));

        assertThat(actors.bySha())
                .as("the null user under the error is no answer that no account owns the email")
                .containsOnlyKeys(other);
        var account = Objects.requireNonNull(actors.bySha().get(other)).getFirst();
        assertThat(account.answered()).isTrue();
        assertThat(Objects.requireNonNull(account.user()).getDatabaseId()).isEqualTo(2L);
        assertThat(actors.stop()).isNull();
    }

    @Test
    void shouldReportAThrottleAnsweredWithValidDataSoItsCommitsWait() {
        var actors = readBody("""
                {"data":{"repository":{"commit0":null}},
                 "errors":[{"type":"RATE_LIMITED","message":"You have exceeded a secondary rate limit."}]}
                """, List.of(SHA));

        assertThat(actors.bySha()).isEmpty();
        assertThat(actors.stop())
                .as("a throttle with HTTP 200 is a wait, not a miss that spends an attempt")
                .isInstanceOf(Pause.class);
    }

    @Test
    void shouldFindAThrottleBehindAnAliasErrorAndKeepOnlyTheNamedAccounts() {
        String named = "b".repeat(40);
        String nobody = "c".repeat(40);
        var actors = readBody("""
                {"data":{"repository":{
                  "commit0":null,
                  "commit1":{"author":{"email":"b@example.com","user":{"login":"b","databaseId":2}},
                             "committer":null,"authors":{"nodes":[]}},
                  "commit2":{"author":{"email":"c@example.com","user":null},"committer":null,"authors":{"nodes":[]}}}},
                 "errors":[{"type":"NOT_FOUND","message":"Could not resolve to a node","path":["repository","commit0"]},
                           {"type":"RATE_LIMITED","message":"API rate limit exceeded"}]}
                """, List.of(SHA, named, nobody));

        assertThat(actors.stop())
                .as("the NOT_FOUND of the first alias does not hide the throttle after it")
                .isInstanceOf(Pause.class);
        assertThat(actors.bySha()).containsOnlyKeys(named, nobody);
        assertThat(Objects.requireNonNull(actors.bySha().get(named)).getFirst().answered())
                .as("a named account stays an answer")
                .isTrue();
        assertThat(Objects.requireNonNull(actors.bySha().get(nobody)).getFirst().answered())
                .as("a null user under a throttle is no answer that no account owns the email")
                .isFalse();
    }

    @Test
    void shouldReadAThrottleUnderACommitAliasAsAThrottleOfTheWholeBatch() {
        String nobody = "c".repeat(40);
        var actors = readBody("""
                {"data":{"repository":{
                  "commit0":null,
                  "commit1":{"author":{"email":"c@example.com","user":null},"committer":null,"authors":{"nodes":[]}}}},
                 "errors":[{"type":"RATE_LIMITED","message":"API rate limit exceeded","path":["repository","commit0"]}]}
                """, List.of(SHA, nobody));

        assertThat(actors.stop()).isInstanceOf(Pause.class);
        assertThat(Objects.requireNonNull(actors.bySha().get(nobody)).getFirst().answered())
                .as("the sibling's null user was cut short by the throttle")
                .isFalse();
    }

    @Test
    void shouldReadGitHubsAbuseDetectionUnderForbiddenAsAThrottleThoughTheQuotaLooksHealthy() {
        var actors = readBody("""
                {"data":null,
                 "errors":[{"type":"FORBIDDEN","message":"You have triggered an abuse detection mechanism."}]}
                """, List.of(SHA));

        assertThat(actors.stop())
                .as("abuse detection is a secondary limit: a wait, not a miss that spends the last attempt")
                .isInstanceOf(Pause.class);
        assertThat(actors.bySha()).isEmpty();
    }

    @Test
    void shouldFindAThrottleBehindANotFoundInAnInvalidResponse() {
        var actors = readBody("""
                {"data":null,
                 "errors":[{"type":"NOT_FOUND","message":"Could not resolve to a Repository"},
                           {"type":"RATE_LIMITED","message":"API rate limit exceeded"}]}
                """, List.of(SHA));

        assertThat(actors.stop())
                .as("the NOT_FOUND before it does not hide the throttle of an invalid response")
                .isInstanceOf(Pause.class);
    }

    private GitHubCommitActorReader.CommitActors refuse(RuntimeException refusal) {
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(graphQlClientProvider.forConnection(eq(1L), eq(connection), any(), any()))
                .thenReturn(client);
        when(client.document(anyString())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.error(refusal));
        return reader.fetchCommitActors("owner/repo", 1L, connection, List.of(SHA, "b".repeat(40)));
    }

    private static WebClientResponseException http(int status) {
        return WebClientResponseException.create(status, "status", new HttpHeaders(), new byte[0], null);
    }

    @Test
    void shouldKeepTheBatchForTheCredentialAfterAnOutage() {
        var before = Instant.now();
        var actors = refuse(http(503));
        assertThat(actors.bySha()).isEmpty();
        assertThat(actors.stop()).isInstanceOfSatisfying(Pause.class, pause -> {
            assertThat(pause.until()).isAfter(before);
            assertThat(pause.cause()).isEqualTo(Pause.Cause.OUTAGE);
        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"type\":\"INTERNAL_ERROR\",\"message\":\"internal\"}",
                "{\"message\":\"Something went wrong while executing your query.\"}"
            })
    void shouldKeepTheBatchAfterAnOutageThatGitHubAnswersWithHttp200(String error) {
        var actors = readBody("{\"data\":null,\"errors\":[" + error + "]}", List.of(SHA));

        assertThat(actors.stop())
                .isInstanceOfSatisfying(
                        Pause.class, pause -> assertThat(pause.cause()).isEqualTo(Pause.Cause.OUTAGE));
    }

    /** For example without the key of the GitHub App. No request about the commits left the server. */
    @Test
    void shouldKeepTheBatchWhenTheReadFailsWithoutAReply() {
        assertThat(refuse(new IllegalStateException("no key")).stop())
                .isInstanceOfSatisfying(
                        Pause.class, pause -> assertThat(pause.cause()).isEqualTo(Pause.Cause.OUTAGE));
    }

    static Stream<Named<RuntimeException>> unusable() {
        return Stream.of(
                Named.of("a refused token", http(401)),
                Named.of("a connection that ended", new ConnectionEndedException(1L)),
                Named.of(
                        "a paused installation",
                        new InstallationSuspendedException(1L, new IllegalStateException("fixture"))),
                Named.of("an installation that is gone", new InstallationNotFoundException(1L)));
    }

    @ParameterizedTest
    @MethodSource("unusable")
    void shouldKeepTheBatchWhenTheConnectionCannotAsk(RuntimeException failure) {
        var actors = refuse(new GraphQlTransportException("failed", failure, mock(GraphQlRequest.class)));

        assertThat(actors.stop()).isEqualTo(new CredentialLost());
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404})
    void shouldLeaveTheCommitsUnansweredWhenAWorkingTokenCannotReadThem(int status) {
        assertThat(refuse(http(status)).stop()).isNull();
    }

    /** The client gives each limit in one form, whatever the answer of GitHub looked like. */
    @Test
    void shouldEndTheReadUntilTheTimeOfTheLimitThatTheClientMet() {
        var until = Instant.now().plusSeconds(600);
        var actors = refuse(new GraphQlTransportException(
                "limited", new ProviderReply.ThrottleException(until), mock(GraphQlRequest.class)));

        assertThat(actors.stop()).isEqualTo(new Pause(until, CredentialGeneration.of(connection)));
        assertThat(actors.bySha()).isEmpty();
    }

    @Test
    void shouldDropTheBatchWhenAnErrorNamesNoCommit() {
        var error = mock(ResponseError.class);
        when(error.getParsedPath()).thenReturn(List.of("repository"));

        assertThat(read(Map.of("author", actor("a@example.com", noUser())), List.of(error)))
                .isEmpty();
    }

    @Test
    void shouldDropTheBatchWhenTheResponseCarriesAnError() {
        var actors = read(Map.of("author", actor("a@example.com", noUser())), List.of(mock(ResponseError.class)));

        assertThat(actors).isEmpty();
    }
}
