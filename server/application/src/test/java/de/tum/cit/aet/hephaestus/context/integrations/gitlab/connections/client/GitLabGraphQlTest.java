package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/* The GraphQL side of the client, over a GitLab that answers from a list and remembers who asked. */
class GitLabGraphQlTest extends BaseUnitTest {
    private static final Duration LONGEST = Duration.ofSeconds(5);
    private static final String GITLAB = "https://gitlab.example.test";
    private static final String LABELS = "query Labels { project { id } }";
    private static final String ISSUES = "query Issues { project { id } }";
    private static final String NOTE = "mutation AddNote { createNote { id } }";

    private static final String DATA = """
            {"data":{"project":{"id":"1"}}}
            """;

    private final MutableClock clock = MutableClock.atFixedInstant();
    private final ConnectedWorkspaces connections = new ConnectedWorkspaces();
    private final ConnectionProblemRecorder problems = mock(ConnectionProblemRecorder.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    /* The address and authorization of each request that reached GitLab, in order. */
    private final List<String> asked = new CopyOnWriteArrayList<>();

    private final List<Boolean> absolute = new CopyOnWriteArrayList<>();
    private final Queue<ClientResponse> answers = new ArrayDeque<>();

    private final GitLabClient calls = GitLabCallsFixture.calls(
            connections,
            problems,
            clock,
            meters,
            () -> WebClient.builder()
                    .filter((request, next) -> {
                        absolute.add(request.url().isAbsolute());
                        return next.exchange(request);
                    })
                    .exchangeFunction(request -> Mono.fromSupplier(() -> {
                        asked.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                        return answers.isEmpty() ? answer(HttpStatus.OK, DATA).build() : answers.remove();
                    })));

    @Test
    void credentialHealthUsesTheOrganizationThatOpenedTheClient() {
        var owner = new OrganizationContext(1, "one.example.org", true);
        var other = new OrganizationContext(2, "two.example.org", false);
        connect(token(10L, 0L, GITLAB, "stored"));
        var client = owner.bind().call(() -> calls.ofWorkspace(1L).graphQl(LONGEST));
        var observed = new CopyOnWriteArrayList<OrganizationContext>();
        doAnswer(call -> {
                    OrganizationContext.current().ifPresent(observed::add);
                    return null;
                })
                .when(problems)
                .observeCredential(1L, grant(10L, 0L, "stored"), clock.instant(), false);
        other.bind().run(() -> assertEnds(client, LABELS, IllegalStateException.class));
        assertThat(asked).isEmpty();
        assertThat(observed).isEmpty();
        assertThat(OrganizationContext.current()).isEmpty();
        read(client, LABELS);
        assertThat(observed).containsExactly(owner);
    }

    @Test
    void shouldReadTheNextPageWithARenewedTokenAndNothingAfterAReconnect() {
        connect(token(10L, 0L, GITLAB + "/", "first"));
        var client = calls.ofWorkspace(1L).graphQl(LONGEST);
        read(client, LABELS);

        connect(token(10L, 0L, GITLAB, "renewed"));
        read(client, LABELS);
        connect(token(10L, 1L, "https://other.example.test", "second"));
        assertEnds(client, LABELS, ConnectionEndedException.class);

        assertThat(absolute).containsExactly(true, true);
        assertThat(asked).containsExactly(GITLAB + "/api/graphql Bearer first", GITLAB + "/api/graphql Bearer renewed");
        verify(problems).observeCredential(1L, grant(10L, 0L, "first"), clock.instant(), false);
        verify(problems).observeCredential(1L, grant(10L, 0L, "renewed"), clock.instant(), false);
        verifyNoMoreInteractions(problems);
    }

    @ParameterizedTest
    @CsvSource({"null", "{\"id\":\"1\"}"})
    void shouldHoldOnlyTheOperationThatGitLabLimitsAndStoreNoPartOfItsAnswer(String project) {
        var client = calls.ofToken(GITLAB, "token").graphQl(LONGEST);
        // GitLab's text for the limit of one operation.
        answers.add(answer(HttpStatus.OK, """
                        {"data":{"project":%s},
                         "errors":[{"message":"This endpoint has been requested too many times. Try again later."}]}
                        """.formatted(project))
                .header("RateLimit-Limit", "2000")
                .header("RateLimit-Remaining", "1500")
                .build());

        assertEnds(client, LABELS, ProviderReply.ThrottleException.class);
        assertEnds(client, LABELS, ProviderReply.ThrottleException.class);

        assertThat(asked).as("the second read is held here").hasSize(1);
        assertThat(meters.counter("gitlab.limits.received").count()).isEqualTo(1);
        assertThat(read(client, ISSUES)).isNotNull();
        clock.advance(ProviderReply.UNNAMED_WAIT);
        assertThat(read(client, LABELS)).isNotNull();
    }

    /* Only the second type reaches the client as an answer of GraphQL. */
    @ParameterizedTest
    @ValueSource(strings = {"application/json", "application/graphql-response+json"})
    void shouldShareTheGeneralLimitWithRest(String type) {
        connect(token(10L, 0L, GITLAB, "stored"));
        var gitlab = calls.ofWorkspace(1L);
        var until = clock.instant().plusSeconds(60);
        answers.add(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.CONTENT_TYPE, type)
                .body("{\"errors\":[{\"message\":\"Retry later\"}]}")
                .header("RateLimit-Limit", "2000")
                .header("RateLimit-Remaining", "0")
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());

        assertEnds(gitlab.graphQl(LONGEST), LABELS, ProviderReply.ThrottleException.class);

        assertThatThrownBy(() -> gitlab.read(LONGEST, String.class, "/projects/{id}", 7))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(until));
        assertThat(asked).hasSize(1);
        assertThat(calls.limitOf(1L, 10L)).isEqualTo(calls.limitOf(1L));
        assertThat(calls.limitOf(1L, 11L)).isEmpty();
        assertThat(calls.limitOf(1L))
                .hasValueSatisfying(limit -> assertThat(limit.throttledUntil()).isEqualTo(until));
        assertThat(meters.counter("gitlab.limits.received").count())
                .as("the client below counts a limit that is a status")
                .isZero();
    }

    @Test
    void shouldRepeatAReadAfterAnOutageAndGiveUpAfterTheThirdAttempt() {
        var client = calls.ofToken(GITLAB, "token").graphQl(LONGEST);
        answers.add(answer(HttpStatus.BAD_GATEWAY, "").build());
        assertThat(read(client, LABELS)).isNotNull();
        assertThat(asked).hasSize(2);

        for (int attempt = 0; attempt < 4; attempt++)
            answers.add(answer(HttpStatus.BAD_GATEWAY, "").build());
        assertEnds(client, LABELS, WebClientResponseException.BadGateway.class);
        assertThat(asked).hasSize(5);
    }

    @Test
    void shouldSendAWriteOnceAfterItsGuardAllowsIt() {
        var guarded = new CopyOnWriteArrayList<String>();
        var gitlab = calls.ofToken(GITLAB, "token");
        answers.add(answer(HttpStatus.BAD_GATEWAY, "").build());

        assertEnds(gitlab.graphQl(LONGEST, guarded::add), NOTE, WebClientResponseException.BadGateway.class);

        assertThat(asked).hasSize(1);
        assertThat(guarded).containsExactly("scm.graphql.AddNote");
        ProviderWriteGuard silent = operation -> {
            throw new UnsupportedOperationException("The restore hold");
        };
        assertEnds(gitlab.graphQl(LONGEST, silent), NOTE, UnsupportedOperationException.class);
        assertEnds(gitlab.graphQl(LONGEST), NOTE, IllegalStateException.class);
        assertThat(asked).as("a refused write leaves not at all").hasSize(1);
    }

    @Test
    void shouldGiveOutTheAnswerOfAWriteThatHappenedBesideALimit() {
        var client = calls.ofToken(GITLAB, "token").graphQl(LONGEST, operation -> {});
        String limit = """
                {"data":{"createNote":%s},"errors":[{"message":"This endpoint has been requested too many times."}]}
                """;
        answers.add(answer(HttpStatus.OK, limit.formatted("{\"id\":\"9\"}")).build());

        assertThat(Objects.requireNonNull(read(client, NOTE))
                        .field("createNote.id")
                        .<String>getValue())
                .isEqualTo("9");

        clock.advance(ProviderReply.UNNAMED_WAIT);
        answers.add(answer(HttpStatus.OK, limit.formatted("null")).build());
        assertEnds(client, NOTE, ProviderReply.ThrottleException.class);
    }

    /* The write may have happened, so its writer must read GitLab before it writes again. */
    @Test
    void shouldGiveTheWriterAnErrorThatNamesNoLimitAlsoWhenItSpentTheLastCall() {
        var client = calls.ofToken(GITLAB, "token").graphQl(LONGEST, operation -> {});
        answers.add(answer(HttpStatus.OK, """
                        {"data":{"createNote":null},"errors":[{"message":"Internal server error"}]}
                        """)
                .header("RateLimit-Limit", "2000")
                .header("RateLimit-Remaining", "0")
                .build());

        assertThat(Objects.requireNonNull(read(client, NOTE)).getErrors()).hasSize(1);

        assertEnds(client, NOTE, ProviderReply.ThrottleException.class);
        assertThat(asked).as("the next call waits").hasSize(1);
    }

    /* An answer of this type reaches the client as an answer of GraphQL, although its status is a refusal. */
    @ParameterizedTest
    @CsvSource({"429, 5", "403, 0"})
    void shouldEndAWriteThatAStatusRefusedForALimit(int status, String remaining) {
        var client = calls.ofToken(GITLAB, "token").graphQl(LONGEST, operation -> {});
        answers.add(ClientResponse.create(HttpStatus.valueOf(status))
                .header(HttpHeaders.CONTENT_TYPE, "application/graphql-response+json")
                .header("RateLimit-Remaining", remaining)
                .body("{\"errors\":[{\"message\":\"Retry later\"}]}")
                .build());

        assertEnds(client, NOTE, ProviderReply.ThrottleException.class);
        assertEnds(client, NOTE, ProviderReply.ThrottleException.class);
        assertThat(asked).hasSize(1);
    }

    /* GitLab also gives UNAUTHORIZED to a good token that may not see one thing. */
    @ParameterizedTest
    @CsvSource({"200, UNAUTHENTICATED, true", "200, UNAUTHORIZED, false", "401, UNAUTHENTICATED, true"})
    void shouldReportTheStoredTokenOnlyWhenGitLabRefusesTheTokenItself(int status, String type, boolean refused) {
        connect(token(10L, 0L, GITLAB, "stored"));
        answers.add(answer(HttpStatus.valueOf(status), """
                        {"errors":[{"message":"refused","extensions":{"type":"%s"}}]}
                        """.formatted(type)).build());

        var failure = catchThrowable(() -> read(calls.ofWorkspace(1L).graphQl(LONGEST), LABELS));

        assertThat(failure == null).isEqualTo(status == 200);

        if (refused) verify(problems).observeCredential(1L, grant(10L, 0L, "stored"), clock.instant(), true);
        verifyNoMoreInteractions(problems);
        assertThat(asked).hasSize(1);
    }

    private static @Nullable ClientGraphQlResponse read(HttpGraphQlClient client, String document) {
        return client.document(document).execute().block(LONGEST);
    }

    private static void assertEnds(HttpGraphQlClient client, String document, Class<? extends Throwable> cause) {
        var failure = catchThrowable(() -> read(client, document));
        assertThat(failure).isNotNull();
        assertThat(ProviderReply.causeOf(failure, cause)).as("%s", failure).isNotNull();
    }

    private void connect(Row access) {
        connections.connect(1L, access);
    }

    private static Row token(long connectionId, long lifecycleGeneration, String serverUrl, String token) {
        return new Row(
                ActiveConnectionFixtures.withGrant(
                        ActiveConnectionFixtures.gitLab(connectionId, 41L, serverUrl),
                        grant(connectionId, lifecycleGeneration, token)),
                new BearerToken(token, null));
    }

    private static ConnectionFencingToken grant(long connectionId, long lifecycleGeneration, String token) {
        return new ConnectionFencingToken(connectionId, IntegrationKind.GITLAB, lifecycleGeneration, token.hashCode());
    }

    private static ClientResponse.Builder answer(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body(body);
    }
}
