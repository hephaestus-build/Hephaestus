package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityResolutionRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityStop.CredentialLost;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityStop.Pause;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CredentialGeneration;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlTestResponses;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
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

class CommitAuthorEnrichmentServiceTest extends BaseUnitTest {

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitContributorRepository contributorRepository;

    @Mock
    private CommitIdentityResolutionRepository identityResolutions;

    @Mock
    private CommitAuthorResolver authorResolver;

    @Mock
    private CommitErasure erasure;

    @Mock
    private GitHubGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitHubGraphQlSyncCoordinator graphQlSyncCoordinator;

    @Mock
    private GitHubExceptionClassifier exceptionClassifier;

    @Mock
    private GitHubUserProcessor userProcessor;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private CommitAuthorEnrichmentService service;

    @BeforeEach
    void setUp() {
        service = new CommitAuthorEnrichmentService(
                commitRepository,
                contributorRepository,
                identityResolutions,
                authorResolver,
                erasure,
                graphQlClientProvider,
                graphQlSyncCoordinator,
                exceptionClassifier,
                userProcessor,
                SourceWritesFixture.over(new PassThroughTransactionTemplate()),
                eventPublisher,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }

    // Tests

    @Nested
    class CommitActors {

        private final ConnectionFencingToken connection = gitHubApp(1L, 1L).fencingToken();

        private static final String SHA = "a".repeat(40);

        @BeforeEach
        void useTheRealClassification() {
            service = new CommitAuthorEnrichmentService(
                    commitRepository,
                    contributorRepository,
                    identityResolutions,
                    authorResolver,
                    erasure,
                    graphQlClientProvider,
                    graphQlSyncCoordinator,
                    new GitHubExceptionClassifier(new SimpleMeterRegistry()),
                    userProcessor,
                    SourceWritesFixture.over(new PassThroughTransactionTemplate()),
                    eventPublisher,
                    Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        }

        private Map<String, List<CommitAuthorEnrichmentService.CommitActor>> read(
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
            return service.fetchCommitActors("owner/repo", 1L, connection, List.of(SHA))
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
            assertThat(Objects.requireNonNull(actors.get(SHA)).get(0).answered())
                    .isTrue();
            assertThat(Objects.requireNonNull(actors.get(SHA)).get(0).user()).isNull();
            assertThat(Objects.requireNonNull(Objects.requireNonNull(actors.get(SHA))
                                    .get(1)
                                    .user())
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
            var actors =
                    read(Map.of("author", actor("a@example.com", Map.of("user", Map.of("login", "a")))), List.of());

            assertThat(Objects.requireNonNull(actors.get(SHA)).getFirst().answered())
                    .isFalse();
        }

        private CommitAuthorEnrichmentService.CommitActors readBody(String body, List<String> shas) {
            var client = mock(HttpGraphQlClient.class);
            var request = mock(GraphQlClient.RequestSpec.class);
            when(graphQlClientProvider.forConnection(eq(1L), eq(connection), any(), any()))
                    .thenReturn(client);
            when(client.document(anyString())).thenReturn(request);
            when(request.execute()).thenReturn(Mono.just(GitHubGraphQlTestResponses.decode(body)));
            return service.fetchCommitActors("owner/repo", 1L, connection, shas);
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
            verify(graphQlSyncCoordinator, never()).handleGraphQlClassification(any());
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
            assertThat(Objects.requireNonNull(actors.bySha().get(named))
                            .getFirst()
                            .answered())
                    .as("a named account stays an answer")
                    .isTrue();
            assertThat(Objects.requireNonNull(actors.bySha().get(nobody))
                            .getFirst()
                            .answered())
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
            assertThat(Objects.requireNonNull(actors.bySha().get(nobody))
                            .getFirst()
                            .answered())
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
            verify(graphQlSyncCoordinator, never()).handleGraphQlClassification(any());
        }

        private CommitAuthorEnrichmentService.CommitActors refuse(RuntimeException refusal) {
            var client = mock(HttpGraphQlClient.class);
            var request = mock(GraphQlClient.RequestSpec.class);
            when(graphQlClientProvider.forConnection(eq(1L), eq(connection), any(), any()))
                    .thenReturn(client);
            when(client.document(anyString())).thenReturn(request);
            when(request.execute()).thenReturn(Mono.error(refusal));
            return service.fetchCommitActors("owner/repo", 1L, connection, List.of(SHA, "b".repeat(40)));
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
            verify(graphQlSyncCoordinator, never()).handleGraphQlClassification(any());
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

    @Nested
    class NoAccountAnswers {

        @Test
        void shouldNotLinkThroughAStoredEmailThatGitHubSaysNoAccountOwns() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("gone@example.com"));
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of("gone@example.com"));
            when(identityResolutions.findNoAccountEmails(1L)).thenReturn(List.of("gone@example.com"));

            service.enrichCommitAuthors(1L, "owner/repo", null, 1L, null);

            verify(authorResolver, never()).resolveByEmail(any(), any(), any());
        }
    }

    @Nested
    class ErasedPeople {

        @Test
        void shouldRemoveANoreplyAddressOfAnErasedPersonWithoutAskingGitHub() {
            String erased = "5+erased@users.noreply.github.com";
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of(erased));
            when(erasure.removeIfErasedNoreply(2L, erased)).thenReturn(true);

            assertThat(service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null))
                    .isZero();

            verify(authorResolver, never()).resolveByEmail(any(), any(), any());
        }
    }

    @Nested
    class SkipConditions {

        @Test
        void shouldReturnZeroWhenNoUnresolvedEmails() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of());
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of());

            int result = service.enrichCommitAuthors(1L, "owner/repo", 1L, 1L, null);

            assertThat(result).isEqualTo(0);
            verify(authorResolver, never()).resolveByEmail(any(), any(), any());
        }
    }

    @Nested
    class EmailBasedEnrichment {

        @Test
        void shouldEnrichAuthorsByEmail() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("author@example.com")) // first call
                    .thenReturn(List.of()); // second call (after enrichment)
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of()) // first call
                    .thenReturn(List.of()); // second call

            when(authorResolver.resolveByEmail(eq("author@example.com"), any(), any()))
                    .thenReturn(42L);
            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("author@example.com", 1L, 42L))
                    .thenReturn(2);

            int result = service.enrichCommitAuthors(1L, "owner/repo", 1L, 1L, null);

            assertThat(result).isEqualTo(2);
            verify(commitRepository).bulkUpdateAuthorIdFromStoredEmail("author@example.com", 1L, 42L);
        }

        @Test
        void shouldEnrichCommittersByEmail() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of())
                    .thenReturn(List.of());
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of("committer@example.com"))
                    .thenReturn(List.of()); // after enrichment

            when(authorResolver.resolveByEmail(eq("committer@example.com"), any(), any()))
                    .thenReturn(99L);
            when(commitRepository.bulkUpdateCommitterIdFromStoredEmail("committer@example.com", 1L, 99L))
                    .thenReturn(1);

            int result = service.enrichCommitAuthors(1L, "owner/repo", 1L, 1L, null);

            assertThat(result).isEqualTo(1);
            verify(commitRepository).bulkUpdateCommitterIdFromStoredEmail("committer@example.com", 1L, 99L);
        }

        @Test
        void shouldSkipUnresolvableEmails() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("unknown@personal.com"))
                    .thenReturn(List.of("unknown@personal.com")); // still unresolved after email pass
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of())
                    .thenReturn(List.of());

            when(authorResolver.resolveByEmail(eq("unknown@personal.com"), any(), any()))
                    .thenReturn(null);

            // ScopeId is null so API pass is skipped
            int result = service.enrichCommitAuthors(1L, "owner/repo", null, 1L, null);

            assertThat(result).isEqualTo(0);
            verify(commitRepository, never()).bulkUpdateAuthorIdFromStoredEmail(any(), anyLong(), anyLong());
        }

        @Test
        void shouldHandleMultipleEmailClusters() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("alice@example.com", "bob@example.com"))
                    .thenReturn(List.of()); // all resolved after email pass
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of())
                    .thenReturn(List.of());

            // Alice resolves, Bob does not
            when(authorResolver.resolveByEmail(eq("alice@example.com"), any(), any()))
                    .thenReturn(10L);
            when(authorResolver.resolveByEmail(eq("bob@example.com"), any(), any()))
                    .thenReturn(null);

            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("alice@example.com", 1L, 10L))
                    .thenReturn(2);

            int result = service.enrichCommitAuthors(1L, "owner/repo", null, 1L, null);

            assertThat(result).isEqualTo(2);
            // Alice's cluster updated, Bob's skipped
            verify(commitRepository).bulkUpdateAuthorIdFromStoredEmail("alice@example.com", 1L, 10L);
            verify(commitRepository, never())
                    .bulkUpdateAuthorIdFromStoredEmail(eq("bob@example.com"), anyLong(), anyLong());
        }
    }

    @Nested
    class ApiBasedEnrichment {

        private static final String SHA = "a".repeat(40);
        private static final String EMAIL = "someone@example.com";
        private final HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        private final ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);

        private Map<String, Object> actor(String email, @Nullable String login) {
            return login == null
                    ? Map.of("email", email)
                    : Map.of("email", email, "user", Map.of("login", login, "databaseId", 5L));
        }

        private Map<String, Object> nobody(String email) {
            Map<String, Object> actor = new HashMap<>(Map.of("email", email));
            actor.put("user", null);
            return actor;
        }

        private void gitHubReturns(Map<String, Object> commit) {
            // No stored email matches, so only the GitHub lookup can link this email.
            when(authorResolver.resolveByEmail(EMAIL, 2L, IdentityProviderType.GITHUB))
                    .thenReturn(null);
            when(commitRepository.findRepresentativeShasByUnresolvedEmail(1L))
                    .thenReturn(List.<Object[]>of(new Object[] {EMAIL, SHA}));
            gitHubAnswers(commit);
            lenient().when(authorResolver.resolveByLogin("author", 2L)).thenReturn(7L);
            lenient().when(authorResolver.resolveByLogin("committer", 2L)).thenReturn(8L);
        }

        @SuppressWarnings("unchecked")
        private void gitHubAnswers(Map<String, Object> commit) {
            ClientResponseField field = mock(ClientResponseField.class);
            when(field.getValue()).thenReturn(commit);
            lenient()
                    .when(field.toEntity(any(ParameterizedTypeReference.class)))
                    .thenReturn(commit);
            when(response.isValid()).thenReturn(true);
            when(response.field("repository.commit0")).thenReturn(field);
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.document(anyString())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(response));
            when(graphQlClientProvider.forScope(eq(1L), any())).thenReturn(client);
        }

        @Test
        void shouldLinkTheAuthorWhenTheAuthorHasTheUnresolvedEmail() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of(EMAIL));
            gitHubReturns(
                    Map.of("author", actor(EMAIL, "author"), "committer", actor("committer@example.com", "committer")));

            service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null);

            verify(commitRepository).bulkUpdateAuthorIdByEmail(EMAIL, 1L, 7L);
            verify(client).document(contains("author { email user"));
            verify(client).document(contains("committer { email user"));
        }

        /** The person added the address to their account after the first answer, and a review waits for the link. */
        @Test
        void shouldAskAgainForACoAuthorAndLinkThemWhenGitHubKnowsTheirAddressNow() {
            String coAuthor = "co-author@example.com";
            when(contributorRepository.findUnlinkedCoAuthors(1L))
                    .thenReturn(List.of(new CommitContributorRepository.UnlinkedCoAuthor(coAuthor, SHA)));
            when(contributorRepository.backfillUserIdByEmail(coAuthor, 1L, 9L)).thenReturn(1);
            when(authorResolver.resolveByLogin("co-author", 2L)).thenReturn(9L);
            gitHubAnswers(Map.of(
                    "author", actor(EMAIL, "author"),
                    "authors", Map.of("nodes", List.of(actor(EMAIL, "author"), actor(coAuthor, "co-author")))));

            assertThat(service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null))
                    .isEqualTo(1);

            verify(client).document(contains("authors(first: 100)"));
            verify(contributorRepository).backfillUserIdByEmail(coAuthor, 1L, 9L);
        }

        @Test
        void shouldRemoveTheEmailOfACoAuthorInsteadOfALinkWhenGitHubNamesAnErasedAccount() {
            String coAuthor = "co-author@example.com";
            when(contributorRepository.findUnlinkedCoAuthors(1L))
                    .thenReturn(List.of(new CommitContributorRepository.UnlinkedCoAuthor(coAuthor, SHA)));
            gitHubAnswers(Map.of(
                    "author",
                    actor(EMAIL, "author"),
                    "authors",
                    Map.of("nodes", List.of(actor(coAuthor, "co-author")))));
            when(authorResolver.resolveByLogin(null, 2L)).thenReturn(null);
            lenient().when(authorResolver.resolveByLogin("co-author", 2L)).thenReturn(9L);
            lenient()
                    .when(contributorRepository.backfillUserIdByEmail(coAuthor, 1L, 9L))
                    .thenReturn(1);
            when(erasure.removeIfErased(eq(2L), any(), eq(coAuthor)))
                    .thenAnswer(call -> Objects.equals(call.getArgument(1), 5L));

            assertThat(service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null))
                    .as("linked rows")
                    .isZero();

            verify(erasure).removeIfErased(2L, 5L, coAuthor);
            verify(contributorRepository, never()).backfillUserIdByEmail(anyString(), anyLong(), any());
        }

        /** The account can be gone at GitHub, so GitHub would name nobody. */
        @Test
        void shouldAskNothingAboutACoAuthorWhoseNoreplyAddressNamesAnErasedAccount() {
            String coAuthor = "5+co-author@users.noreply.github.com";
            when(contributorRepository.findUnlinkedCoAuthors(1L))
                    .thenReturn(List.of(new CommitContributorRepository.UnlinkedCoAuthor(coAuthor, SHA)));
            when(erasure.removeIfErasedNoreply(2L, coAuthor)).thenReturn(true);

            assertThat(service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null))
                    .as("linked rows")
                    .isZero();

            verify(graphQlClientProvider, never()).forScope(anyLong(), any());
        }

        @Test
        void shouldRemoveTheEmailInsteadOfALinkWhenGitHubNamesAnErasedAccount() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of(EMAIL));
            gitHubReturns(
                    Map.of("author", actor(EMAIL, "author"), "committer", actor("committer@example.com", "committer")));
            lenient()
                    .when(commitRepository.bulkUpdateAuthorIdByEmail(EMAIL, 1L, 7L))
                    .thenReturn(1);
            when(erasure.removeIfErased(eq(2L), any(), eq(EMAIL)))
                    .thenAnswer(call -> Objects.equals(call.getArgument(1), 5L));

            assertThat(service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null))
                    .as("linked commits")
                    .isZero();

            verify(erasure).removeIfErased(2L, 5L, EMAIL);
            verify(commitRepository, never()).bulkUpdateAuthorIdByEmail(anyString(), anyLong(), any());
        }

        /** An address can have a new owner, so only an answer without an account may lead to the kept addresses. */
        @Test
        void shouldAskAboutAnEmailWithoutAnAccountOnlyAfterGitHubSaysSo() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of(EMAIL));
            gitHubReturns(Map.of("author", nobody(EMAIL)));

            service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null);

            var order = inOrder(graphQlClientProvider, erasure);
            order.verify(graphQlClientProvider).forScope(anyLong(), any());
            order.verify(erasure).removeIfErased(2L, null, EMAIL);
        }

        /** One commit can stand for the emails of its author and of its committer. */
        @Test
        void shouldReadTheAnswerAboutBothActorsOfOneCommit() {
            String committer = "committer@example.com";
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of(EMAIL));
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of(committer));
            when(commitRepository.findRepresentativeShasByUnresolvedEmail(1L))
                    .thenReturn(List.of(new Object[] {EMAIL, SHA}, new Object[] {committer, SHA}));
            gitHubAnswers(Map.of("author", nobody(EMAIL), "committer", nobody(committer)));

            service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null);

            verify(erasure).removeIfErased(2L, null, EMAIL);
            verify(erasure).removeIfErased(2L, null, committer);
        }

        /** A null user beside an error can be somebody whose account GitHub could not read. */
        @Test
        void shouldReadNoAnswerFromANullUserBesideAnError() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of(EMAIL));
            gitHubReturns(Map.of("author", nobody(EMAIL)));
            when(response.getErrors()).thenReturn(List.of(mock(ResponseError.class)));

            service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null);

            verify(erasure, never()).removeIfErased(anyLong(), any(), anyString());
        }

        @Test
        void shouldAskAboutACoAuthorWithoutAnAccountOnlyAfterGitHubSaysSo() {
            String coAuthor = "co-author@example.com";
            when(contributorRepository.findUnlinkedCoAuthors(1L))
                    .thenReturn(List.of(new CommitContributorRepository.UnlinkedCoAuthor(coAuthor, SHA)));
            gitHubReturns(Map.of("authors", Map.of("nodes", List.of(nobody(coAuthor)))));

            service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null);

            var order = inOrder(graphQlClientProvider, erasure);
            order.verify(graphQlClientProvider).forScope(anyLong(), any());
            order.verify(erasure).removeIfErased(2L, null, coAuthor);
        }

        @Test
        void shouldLinkNobodyWhenOnlyTheOtherActorOfTheCommitIsResolved() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of(EMAIL));
            gitHubReturns(
                    Map.of("author", actor(EMAIL, null), "committer", actor("committer@example.com", "committer")));

            service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null);

            verify(commitRepository, never()).bulkUpdateAuthorIdByEmail(anyString(), anyLong(), any());
        }

        @Test
        void shouldLinkNobodyWhenTheCommittersEmailIsUnresolvedAndOnlyTheAuthorIsResolved() {
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of(EMAIL));
            gitHubReturns(Map.of("author", actor("author@example.com", "author"), "committer", actor(EMAIL, null)));

            service.enrichCommitAuthors(1L, "owner/repo", 1L, 2L, null);

            verify(commitRepository, never()).bulkUpdateCommitterIdByEmail(anyString(), anyLong(), any());
        }

        @Test
        void shouldSkipApiEnrichmentWhenScopeIdNull() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("unknown@personal.com"))
                    .thenReturn(List.of("unknown@personal.com")); // still unresolved
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of())
                    .thenReturn(List.of());

            when(authorResolver.resolveByEmail(eq("unknown@personal.com"), any(), any()))
                    .thenReturn(null);

            int result = service.enrichCommitAuthors(1L, "owner/repo", null, 1L, null);

            assertThat(result).isEqualTo(0);
        }
    }

    @Nested
    class CombinedEnrichment {

        @Test
        void shouldEnrichBothAuthorAndCommitter() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("author@example.com"))
                    .thenReturn(List.of()); // resolved after email pass
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of("committer@example.com"))
                    .thenReturn(List.of()); // resolved after email pass

            when(authorResolver.resolveByEmail(eq("author@example.com"), any(), any()))
                    .thenReturn(10L);
            when(authorResolver.resolveByEmail(eq("committer@example.com"), any(), any()))
                    .thenReturn(20L);
            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("author@example.com", 1L, 10L))
                    .thenReturn(1);
            when(commitRepository.bulkUpdateCommitterIdFromStoredEmail("committer@example.com", 1L, 20L))
                    .thenReturn(1);

            int result = service.enrichCommitAuthors(1L, "owner/repo", 1L, 1L, null);

            assertThat(result).isEqualTo(2);
            verify(commitRepository).bulkUpdateAuthorIdFromStoredEmail("author@example.com", 1L, 10L);
            verify(commitRepository).bulkUpdateCommitterIdFromStoredEmail("committer@example.com", 1L, 20L);
        }

        @Test
        void shouldCountEmailAndApiEnrichmentsSeparately() {
            // alice@example.com can be resolved by email, unknown@personal.com cannot
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("alice@example.com", "unknown@personal.com"))
                    .thenReturn(List.of("unknown@personal.com"));
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of())
                    .thenReturn(List.of());

            // Email pass resolves alice but not unknown
            when(authorResolver.resolveByEmail(eq("alice@example.com"), any(), any()))
                    .thenReturn(10L);
            when(authorResolver.resolveByEmail(eq("unknown@personal.com"), any(), any()))
                    .thenReturn(null);
            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("alice@example.com", 1L, 10L))
                    .thenReturn(1);

            // API pass would be attempted for unknown@personal.com but since we're not mocking
            // the GraphQL client, the API fetch will fail/return empty.
            // The service handles this gracefully — no crash, just 0 from API.

            int result = service.enrichCommitAuthors(1L, "owner/repo", 1L, 1L, null);

            // Only the email-resolved enrichment should count
            assertThat(result).isGreaterThanOrEqualTo(1);
        }
    }

    @Nested
    class EdgeCases {

        @Test
        void shouldHandleSameEmailForAuthorAndCommitter() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("same@example.com"))
                    .thenReturn(List.of());
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of("same@example.com"))
                    .thenReturn(List.of());

            when(authorResolver.resolveByEmail(eq("same@example.com"), any(), any()))
                    .thenReturn(10L);
            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("same@example.com", 1L, 10L))
                    .thenReturn(1);
            when(commitRepository.bulkUpdateCommitterIdFromStoredEmail("same@example.com", 1L, 10L))
                    .thenReturn(1);

            int result = service.enrichCommitAuthors(1L, "owner/repo", null, 1L, null);

            assertThat(result).isEqualTo(2);
        }

        @Test
        @DisplayName("should not count enrichments when bulk update returns 0")
        void shouldNotCountZeroUpdates() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("author@example.com"))
                    .thenReturn(List.of());
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of())
                    .thenReturn(List.of());

            when(authorResolver.resolveByEmail(eq("author@example.com"), any(), any()))
                    .thenReturn(42L);
            // Bulk update returns 0 (already resolved by concurrent process)
            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("author@example.com", 1L, 42L))
                    .thenReturn(0);

            int result = service.enrichCommitAuthors(1L, "owner/repo", null, 1L, null);

            assertThat(result).isEqualTo(0);
        }
    }

    @Nested
    class UnresolvableEmailFiltering {

        @Test
        void shouldFilterNoreplyFromAuthorEmails() {
            // noreply@github.com is the only unresolved email — should be filtered out
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("noreply@github.com"));
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of());

            int result = service.enrichCommitAuthors(1L, "owner/repo", 1L, 1L, null);

            assertThat(result).isEqualTo(0);
            // Should never attempt to resolve the unresolvable email
            verify(authorResolver, never()).resolveByEmail(eq("noreply@github.com"), any(), any());
        }

        @Test
        void shouldFilterNoreplyFromCommitterEmails() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of());
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of("noreply@github.com"));

            int result = service.enrichCommitAuthors(1L, "owner/repo", 1L, 1L, null);

            assertThat(result).isEqualTo(0);
            verify(authorResolver, never()).resolveByEmail(eq("noreply@github.com"), any(), any());
        }

        @Test
        void shouldFilterNoreplyButProcessOtherEmails() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("noreply@github.com", "real@example.com"))
                    .thenReturn(List.of()); // after enrichment
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of("noreply@github.com"))
                    .thenReturn(List.of());

            when(authorResolver.resolveByEmail(eq("real@example.com"), any(), any()))
                    .thenReturn(42L);
            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("real@example.com", 1L, 42L))
                    .thenReturn(3);

            int result = service.enrichCommitAuthors(1L, "owner/repo", null, 1L, null);

            assertThat(result).isEqualTo(3);
            // noreply should be filtered, real email should be resolved
            verify(authorResolver, never()).resolveByEmail(eq("noreply@github.com"), any(), any());
            verify(authorResolver).resolveByEmail(eq("real@example.com"), any(), any());
        }
    }

    @Nested
    class DomainEventPublishing {

        @Test
        void shouldPublishReconciledEventWhenEnrichmentOccurs() {
            Repository repository = new Repository();
            repository.setId(1L);
            repository.setNameWithOwner("owner/repo");
            repository.setDefaultBranch("main");

            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of("author@example.com"))
                    .thenReturn(List.of());
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of())
                    .thenReturn(List.of());
            when(authorResolver.resolveByEmail(eq("author@example.com"), any(), any()))
                    .thenReturn(42L);
            when(commitRepository.bulkUpdateAuthorIdFromStoredEmail("author@example.com", 1L, 42L))
                    .thenReturn(2);

            int result = service.enrichCommitAuthors(1L, "owner/repo", 7L, 1L, repository);

            assertThat(result).isEqualTo(2);

            ArgumentCaptor<ScmDomainEvent.CommitAuthorsReconciled> captor =
                    ArgumentCaptor.forClass(ScmDomainEvent.CommitAuthorsReconciled.class);
            verify(eventPublisher).publishEvent(captor.capture());
            ScmDomainEvent.CommitAuthorsReconciled event = captor.getValue();
            assertThat(event.repositoryId()).isEqualTo(1L);
            assertThat(event.context().providerType()).isEqualTo(IdentityProviderType.GITHUB);
            assertThat(event.context().scopeId()).isEqualTo(7L);
            assertThat(event.context().repository()).isNotNull();
            assertThat(event.context().repository().id()).isEqualTo(1L);
            assertThat(event.context().repository().nameWithOwner()).isEqualTo("owner/repo");
        }

        @Test
        void shouldNotPublishWhenNothingEnriched() {
            when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(1L))
                    .thenReturn(List.of());
            when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(1L))
                    .thenReturn(List.of());

            int result = service.enrichCommitAuthors(1L, "owner/repo", 7L, 1L, null);

            assertThat(result).isEqualTo(0);
            verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.CommitAuthorsReconciled.class));
        }
    }
}
