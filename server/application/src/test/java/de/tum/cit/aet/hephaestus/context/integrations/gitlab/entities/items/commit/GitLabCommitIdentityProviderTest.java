package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withGrant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider.Batch;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider.Question;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityStop.CredentialLost;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityStop.Pause;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CredentialGeneration;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.ProviderCredentialPauseRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitLabCommitIdentityProviderTest extends BaseUnitTest {
    private static final String SHA = "a".repeat(40);
    private static final Question QUESTION = new Question(SHA, "someone@example.com");

    private final ActiveConnection connection = withGrant(
            gitLab(10L, 41L, "https://gitlab.example.test"),
            new ConnectionFencingToken(10L, IntegrationKind.GITLAB, 1L, 2L));

    @Mock
    private ActiveConnections connections;

    @Mock
    private ConnectionStatus connectionStatus;

    private final ConnectedWorkspaces credentials = new ConnectedWorkspaces();

    @Mock
    private ProviderCredentialPauseRepository pauses;

    @Mock
    private GitLabSyncProperties properties;

    @Mock
    private GitLabUserService users;

    @Mock
    private Removals removals;

    private GitLabCommitIdentityProvider provider;
    private final AtomicInteger calls = new AtomicInteger();
    private ClientResponse answer = ClientResponse.create(HttpStatus.OK).build();

    @BeforeEach
    void setUp() {
        var gitlab = GitLabCallsFixture.answeredBy(
                credentials,
                request -> Mono.fromSupplier(() -> {
                    calls.incrementAndGet();
                    return answer.mutate().build();
                }));
        provider = new GitLabCommitIdentityProvider(
                new GitLabGraphQlClientProvider(gitlab),
                properties,
                users,
                removals,
                connections,
                connectionStatus,
                pauses);
        credentials.connect(9L, new Row(connection, new BearerToken("synthetic-token", null)));
        lenient().when(connections.findForRequests(9L, 10L)).thenReturn(Optional.of(connection));
        lenient().when(connectionStatus.hasToken(9L, 10L)).thenReturn(true);
        lenient().when(properties.graphqlTimeout()).thenReturn(Duration.ofSeconds(2));
    }

    private Map<Question, Answer> ask(String body) {
        return ask(HttpStatus.OK, new HttpHeaders(), body).answers();
    }

    private Batch ask(HttpStatus status, HttpHeaders headers, String body) {
        return ask(status, headers, body, Set.of(QUESTION));
    }

    private Batch ask(HttpStatus status, HttpHeaders headers, String body, Set<Question> questions) {
        answer = ClientResponse.create(status)
                .headers(target -> target.addAll(headers))
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body(body)
                .build();
        return provider.answer("org/project", 7L, 9L, connection, questions);
    }

    private static String commit(String fields) {
        return "{\"data\":{\"project\":{\"repository\":{\"commit\":{\"sha\":\"" + SHA + "\"," + fields + "}}}}}";
    }

    private static String actor() {
        return commit("\"authorEmail\":\"SOMEONE@example.com\",\"author\":{"
                + "\"id\":\"gid://gitlab/User/42\",\"username\":\"writer\",\"bot\":false}");
    }

    @Test
    void shouldResolveTheAuthorWithTheSameEmailThroughTheProviderId() {
        var local = new ProviderUser();
        local.setId(3L);
        when(users.findOrCreateUser(any(GitLabUserLookup.class), anyLong())).thenReturn(local);
        assertThat(ask(actor())).containsEntry(QUESTION, new Answer.Account(3L, 42L));
        assertThat(calls).hasValue(1);
    }

    @Test
    void shouldClearOnlyWhenGitLabExplicitlyReportsNoAccountForTheEmail() {
        assertThat(ask(commit("\"authorEmail\":\"someone@example.com\",\"author\":null")))
                .containsEntry(QUESTION, new Answer.NoAccount());
        verifyNoInteractions(users);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"authorEmail\":\"someone@example.com\"",
                "\"authorEmail\":\"other@example.com\",\"author\":null",
                "\"authorEmail\":null,\"author\":null"
            })
    void shouldLeaveAMissingOrDifferentAuthorUnanswered(String fields) {
        assertThat(ask(commit(fields))).isEmpty();
        verifyNoInteractions(users);
    }

    @Test
    void shouldNotLinkAnErasedAccount() {
        when(removals.isRemoved(7L, "42", null)).thenReturn(true);
        assertThat(ask(actor())).containsEntry(QUESTION, new Answer.Erased());
        verifyNoInteractions(users);
    }

    @Test
    void shouldLeaveErrorsAndMissingCommitsUnanswered() {
        assertThat(ask("{\"data\":{\"project\":{\"repository\":{\"commit\":null}}}}"))
                .isEmpty();
        var batch = ask(HttpStatus.OK, new HttpHeaders(), "{\"errors\":[{\"message\":\"unavailable\"}]}");
        assertThat(batch).isEqualTo(new Batch(Map.of(), null));
        verifyNoInteractions(users);
    }

    @Test
    void shouldReportALostCredentialWhenItIsUnreadableFromTheStart() {
        credentials.connect(9L, () -> {
            throw new MissingCredentialKeyException("no key");
        });

        var batch = ask(HttpStatus.OK, new HttpHeaders(), actor());

        assertThat(batch.stop()).isEqualTo(new CredentialLost());
        assertThat(calls).hasValue(0);
    }

    @Test
    void shouldNotAskAReplacementCredentialOnTheSameServer() {
        var changed = withGrant(connection, new ConnectionFencingToken(10L, IntegrationKind.GITLAB, 1L, 3L));
        when(connections.findForRequests(9L, 10L)).thenReturn(Optional.of(changed));

        var batch = ask(HttpStatus.OK, new HttpHeaders(), actor());

        assertThat(batch.stop()).isEqualTo(new CredentialLost());
        assertThat(calls).hasValue(0);
        verifyNoInteractions(users);
    }

    @Test
    void shouldReportALostCredentialWhenItBecomesUnreadable() {
        when(connectionStatus.hasToken(9L, 10L)).thenThrow(new MissingCredentialKeyException("no key"));

        var batch = ask(HttpStatus.OK, new HttpHeaders(), actor());

        assertThat(batch.stop()).isEqualTo(new CredentialLost());
        assertThat(batch.answers()).isEmpty();
        assertThat(calls).hasValue(0);
    }

    private static final Set<Question> TWO_QUESTIONS =
            new LinkedHashSet<>(List.of(QUESTION, new Question("b".repeat(40), "second@example.com")));

    @ParameterizedTest
    @ValueSource(ints = {401, 200})
    void shouldAskNothingMoreWithATokenThatGitLabJustRefused(int status) {
        var batch = ask(
                HttpStatus.valueOf(status),
                new HttpHeaders(),
                "{\"errors\":[{\"message\":\"Invalid token\",\"extensions\":{\"code\":\"UNAUTHENTICATED\"}}]}",
                TWO_QUESTIONS);

        assertThat(batch).isEqualTo(new Batch(Map.of(), new CredentialLost()));
        assertThat(calls).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404})
    void shouldAskTheNextQuestionWhenAWorkingTokenCannotReadOneCommit(int status) {
        var batch = ask(HttpStatus.valueOf(status), new HttpHeaders(), "{}", TWO_QUESTIONS);

        assertThat(batch).isEqualTo(new Batch(Map.of(), null));
        assertThat(calls).hasValue(2);
    }

    @Test
    void shouldReadAServerErrorInAnAnswerAsAnOutage() {
        var batch = ask(
                HttpStatus.OK,
                new HttpHeaders(),
                "{\"errors\":[{\"message\":\"internal\",\"extensions\":{\"code\":\"INTERNAL_ERROR\"}}]}",
                TWO_QUESTIONS);

        assertThat(batch.stop())
                .isInstanceOfSatisfying(
                        Pause.class, pause -> assertThat(pause.cause()).isEqualTo(Pause.Cause.OUTAGE));
    }

    @Test
    void shouldKeepUnansweredQuestionsForTheCredentialAfterAnOutage() {
        var before = Instant.now();
        var questions = new LinkedHashSet<>(List.of(
                QUESTION,
                new Question("b".repeat(40), "second@example.com"),
                new Question("c".repeat(40), "third@example.com")));
        var batch = ask(HttpStatus.BAD_GATEWAY, new HttpHeaders(), "{}", questions);
        assertThat(calls).as("three attempts for each of two questions").hasValue(6);
        assertThat(batch.answers()).isEmpty();
        assertThat(batch.stop()).isInstanceOfSatisfying(Pause.class, pause -> {
            assertThat(pause.credential()).isEqualTo(new CredentialGeneration(10L, 2L));
            assertThat(pause.until()).isAfter(before);
            assertThat(pause.cause()).isEqualTo(Pause.Cause.OUTAGE);
        });
        verifyNoInteractions(users);
    }

    @Test
    void shouldDeferUntilGitLabsResetWhenA429Arrives() {
        Instant reset = Instant.now().plus(Duration.ofMinutes(40)).truncatedTo(ChronoUnit.SECONDS);
        var headers = new HttpHeaders();
        headers.add("RateLimit-Limit", "2000");
        headers.add("RateLimit-Remaining", "0");
        headers.add("RateLimit-Reset", Long.toString(reset.getEpochSecond()));

        var batch = ask(HttpStatus.TOO_MANY_REQUESTS, headers, "{\"message\":\"Retry later\"}");
        assertThat(batch.answers()).isEmpty();
        assertThat(batch.stop()).isEqualTo(new Pause(reset, new CredentialGeneration(10L, 2L)));
        verifyNoInteractions(users);
    }
}
