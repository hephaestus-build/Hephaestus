package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/** The client over a GitLab that answers from a list and remembers who asked. */
class GitLabRestCallsTest extends BaseUnitTest {
    private static final Duration LONGEST = Duration.ofSeconds(5);
    private static final String GITLAB = "https://gitlab.example.test";

    private final MutableClock clock = MutableClock.atFixedInstant();
    private final ConnectedWorkspaces connections = new ConnectedWorkspaces();
    private final ConnectionProblemRecorder problems = mock(ConnectionProblemRecorder.class);

    /** The server, path and authorization of each request that reached GitLab, in order. */
    private final List<String> asked = new ArrayList<>();

    private final Queue<ClientResponse> answers = new ArrayDeque<>();
    private Duration answerTakes = Duration.ZERO;

    private final GitLabClient calls = GitLabCallsFixture.calls(
            connections,
            problems,
            clock,
            new SimpleMeterRegistry(),
            () -> WebClient.builder()
                    .exchangeFunction(request -> Mono.fromSupplier(() -> {
                        asked.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                        clock.advance(answerTakes);
                        return answers.isEmpty() ? answer(HttpStatus.OK, "{}").build() : answers.remove();
                    })));

    @Test
    void shouldSendTheTokenOnlyToTheServerThatItIsStoredWith() {
        connect(1L, token(10L, 0L, GITLAB + "/", "stored"));

        assertThat(read(calls.ofWorkspace(1L))).isEqualTo("{}");

        assertThat(asked).containsExactly(GITLAB + "/api/v4/projects/7 Bearer stored");
        verify(problems).observeCredential(1L, grant(10L, 0L, "stored"), clock.instant(), false);
    }

    @Test
    void shouldKeepTheNamedConnectionAndPurposeAcrossRetriesAndStopAtReplacement() {
        connect(1L, token(10L, 0L, GITLAB, "selected"));
        assertThatThrownBy(() -> calls.ofWorkspace(1L, 11L)).isInstanceOf(ConnectionEndedException.class);
        connections.suspend(1L);
        assertThatThrownBy(() -> calls.ofWorkspace(1L, 10L)).isInstanceOf(ConnectionEndedException.class);
        var access = calls.ofWorkspace(1L, 10L, ConnectionPurpose.STARTED_WRITE);
        answers.add(answer(HttpStatus.BAD_GATEWAY, "").build());

        assertThat(read(access)).isEqualTo("{}");
        connect(1L, token(10L, 0L, GITLAB, "replacement"));
        assertThatThrownBy(() -> read(access)).isInstanceOf(ConnectionEndedException.class);
        assertThat(asked)
                .containsExactly(
                        GITLAB + "/api/v4/projects/7 Bearer selected", GITLAB + "/api/v4/projects/7 Bearer selected");
    }

    @Test
    void aPausedConnectionServesOnlyTheRemovalOfWhatHephaestusWrote() {
        var fence = grant(10L, 0L, "selected");
        connect(1L, token(10L, 0L, GITLAB, "selected"));
        connections.pause(1L);

        assertThatThrownBy(() -> calls.ofWorkspace(1L, fence)).isInstanceOf(ConnectionEndedException.class);
        assertThat(read(calls.ofWorkspace(1L, fence, ConnectionPurpose.PERSON_ERASURE)))
                .isEqualTo("{}");
        assertThat(asked).containsExactly(GITLAB + "/api/v4/projects/7 Bearer selected");
    }

    @Test
    void exactReadStopsAtCredentialReplacementAndRejectsOtherTools() {
        connect(1L, token(10L, 0L, GITLAB, "first"));
        var access = calls.ofWorkspace(1L, grant(10L, 0L, "first"));
        assertThat(read(access)).isEqualTo("{}");
        connect(1L, token(10L, 0L, GITLAB, "second"));
        assertThatThrownBy(() -> read(access)).isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> calls.ofWorkspace(1L, grant(11L, 0L, "second")))
                .isInstanceOf(ConnectionEndedException.class);
        var other = new ConnectionFencingToken(10L, IntegrationKind.GITHUB, 0L, 0L);
        assertThatThrownBy(() -> calls.ofWorkspace(1L, other)).isInstanceOf(ConnectionEndedException.class);
        assertThat(asked).containsExactly(GITLAB + "/api/v4/projects/7 Bearer first");
    }

    @Test
    void shouldEncodeWhatAVariableHolds() {
        calls.ofToken(GITLAB, "new")
                .read(LONGEST, String.class, "/projects/{id}/repository/commits?ref_name={branch}", 7, "feature/a+b");

        assertThat(asked)
                .containsExactly(GITLAB + "/api/v4/projects/7/repository/commits?ref_name=feature%2Fa%2Bb Bearer new");
    }

    @Test
    void shouldSendNoTokenWhenTheReadIsPublic() {
        assertThat(read(calls.withoutToken(GITLAB))).isEqualTo("{}");

        assertThat(asked).containsExactly(GITLAB + "/api/v4/projects/7 null");
        verifyNoInteractions(problems);
    }

    @Test
    void shouldGiveNoAccessWithoutAnActiveGitLabConnection() {
        assertThatThrownBy(() -> calls.ofWorkspace(1L)).isInstanceOf(IllegalStateException.class);

        connections.connect(
                1L,
                new Row(
                        ActiveConnectionFixtures.gitHubToken(5L, "https://github.com"),
                        new BearerToken("ghp-test-token", null)));
        assertThatThrownBy(() -> calls.ofWorkspace(1L)).isInstanceOf(IllegalStateException.class);

        connect(1L, new Row(ActiveConnectionFixtures.gitLab(5L, 41L, GITLAB), null));
        assertThatThrownBy(() -> calls.ofWorkspace(1L)).isInstanceOf(IllegalStateException.class);
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldSendNothingForTheNextPageAfterAReconnect() {
        connect(1L, token(10L, 0L, GITLAB, "first"));
        var gitlab = calls.ofWorkspace(1L);
        read(gitlab);

        connect(1L, token(10L, 1L, "https://other.example.test", "second"));
        assertThatThrownBy(() -> read(gitlab)).isInstanceOf(ConnectionEndedException.class);
        connect(1L, token(11L, 0L, "https://other.example.test", "third"));
        assertThatThrownBy(() -> read(gitlab)).isInstanceOf(ConnectionEndedException.class);
        connections.disconnect(1L);
        assertThatThrownBy(() -> read(gitlab)).isInstanceOf(ConnectionEndedException.class);

        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldReadTheNextPageWithARenewedToken() {
        connect(1L, token(10L, 0L, GITLAB, "first"));
        var gitlab = calls.ofWorkspace(1L);
        read(gitlab);

        connect(1L, token(10L, 0L, GITLAB, "renewed"));
        read(gitlab);

        assertThat(asked)
                .containsExactly(
                        GITLAB + "/api/v4/projects/7 Bearer first", GITLAB + "/api/v4/projects/7 Bearer renewed");
    }

    @Test
    void shouldShareTheGeneralLimitBetweenWorkspacesWithOneTokenOnly() {
        connect(1L, token(10L, 0L, GITLAB, "shared"));
        connect(2L, token(11L, 0L, GITLAB, "shared"));
        connect(3L, token(12L, 0L, GITLAB, "own"));
        connect(4L, token(13L, 0L, "https://other.example.test", "shared"));
        var until = clock.instant().plusSeconds(60);
        answers.add(generalLimit(until).header(HttpHeaders.RETRY_AFTER, "60").build());

        assertThatThrownBy(() -> read(calls.ofWorkspace(1L))).isInstanceOf(ProviderReply.ThrottleException.class);

        assertThatThrownBy(() -> calls.ofWorkspace(2L).read(LONGEST, String.class, "/projects/{id}/merge_requests", 8))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(until));
        assertThat(asked).as("the second workspace sends nothing").hasSize(1);
        assertThat(read(calls.ofWorkspace(3L))).isEqualTo("{}");
        assertThat(read(calls.ofWorkspace(4L))).isEqualTo("{}");
        verify(problems, never()).observeCredential(anyLong(), any(), any(), eq(true));

        clock.advance(Duration.ofSeconds(60));
        assertThat(read(calls.ofWorkspace(2L))).isEqualTo("{}");
    }

    @Test
    void shouldWaitUntilTheNewWindowWhenOnlyTheResetNamesATime() {
        var gitlab = calls.ofToken(GITLAB, "token");
        var until = clock.instant().plusSeconds(45);
        answers.add(generalLimit(until).build());

        assertThatThrownBy(() -> read(gitlab))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(until));
    }

    @Test
    void shouldHoldOnlyTheAddressWhenTheLimitIsForOneAddress() {
        var gitlab = calls.ofToken(GITLAB, "token");
        answers.add(answer(HttpStatus.TOO_MANY_REQUESTS, "{}")
                .header(HttpHeaders.RETRY_AFTER, "600")
                .build());
        assertThatThrownBy(() -> read(gitlab)).isInstanceOf(ProviderReply.ThrottleException.class);

        assertThatThrownBy(() -> gitlab.read(LONGEST, String.class, "/projects/{id}?statistics=true", 8))
                .as("another project at the same address")
                .isInstanceOf(ProviderReply.ThrottleException.class);
        assertThat(asked).hasSize(1);
        assertThat(gitlab.read(LONGEST, String.class, "/projects/{id}/users", 7).getBody())
                .isEqualTo("{}");
    }

    @Test
    void shouldWaitUntilTheResetAlsoWhenTheAnswerDoesNotNameTheGeneralLimit() {
        var until = clock.instant().plus(Duration.ofMinutes(5)).truncatedTo(ChronoUnit.SECONDS);
        answers.add(answer(HttpStatus.TOO_MANY_REQUESTS, "{}")
                .header("RateLimit-Reset", Long.toString(until.getEpochSecond()))
                .build());

        assertThatThrownBy(() -> read(calls.ofToken(GITLAB, "token")))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(until));
    }

    @Test
    void shouldWaitLongerWhenALimitWithoutATimeRepeats() {
        var gitlab = calls.ofToken(GITLAB, "token");
        for (int minutes : List.of(1, 2, 4)) {
            clock.advance(Duration.ofSeconds(1));
            answers.add(answer(HttpStatus.TOO_MANY_REQUESTS, "{}").build());
            var until = clock.instant().plus(Duration.ofMinutes(minutes));
            assertThatThrownBy(() -> read(gitlab))
                    .isInstanceOfSatisfying(
                            ProviderReply.ThrottleException.class,
                            limited -> assertThat(limited.until()).isEqualTo(until));
            clock.advance(Duration.ofMinutes(minutes));
        }
    }

    @Test
    void shouldRepeatAReadAfterAnOutageAndGiveUpAfterTheThirdAttempt() {
        var gitlab = calls.ofToken(GITLAB, "token");
        answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());
        assertThat(read(gitlab)).isEqualTo("{}");
        assertThat(asked).hasSize(2);

        for (int attempt = 0; attempt < 4; attempt++) {
            answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());
        }
        assertThatThrownBy(() -> read(gitlab)).isInstanceOf(WebClientResponseException.BadGateway.class);
        assertThat(asked).hasSize(5);
    }

    @ParameterizedTest
    @ValueSource(ints = {502, 503})
    void shouldSendAWriteOnceAlsoAfterAnOutage(int status) {
        connect(1L, token(10L, 0L, GITLAB, "stored"));
        answers.add(answer(HttpStatus.valueOf(status), "{}").build());

        assertThatThrownBy(() -> write(calls.ofWorkspace(1L), operation -> {}))
                .isInstanceOf(WebClientResponseException.class);

        assertThat(asked).containsExactly(GITLAB + "/api/v4/projects/7/notes Bearer stored");
    }

    @Test
    void shouldAskTheWriterLastAndSendNothingWhenItRefuses() {
        var refusal = new IllegalStateException("The restore hold");
        var gitlab = calls.ofToken(GITLAB, "token");

        assertThatThrownBy(() -> write(gitlab, operation -> {
                    assertThat(operation).isEqualTo("note");
                    throw refusal;
                }))
                .isSameAs(refusal);

        answers.add(answer(HttpStatus.TOO_MANY_REQUESTS, "{}").build());
        assertThatThrownBy(() -> write(gitlab, operation -> {})).isInstanceOf(ProviderReply.ThrottleException.class);
        assertThatThrownBy(() -> write(gitlab, operation -> {
                    throw refusal;
                }))
                .as("a limit holds the write before its writer is asked")
                .isInstanceOf(ProviderReply.ThrottleException.class);
        assertThatThrownBy(() -> gitlab.checkLimit(HttpMethod.POST, "/projects/{id}/notes"))
                .as("the writer can ask before it starts")
                .isInstanceOf(ProviderReply.ThrottleException.class);
        gitlab.checkLimit(HttpMethod.POST, "/projects/{id}/discussions");
        assertThat(asked).hasSize(1);
        assertThat(gitlab.read(LONGEST, String.class, "/projects/{id}/notes", 7).getBody())
                .as("reads at the address have their own limit")
                .isEqualTo("{}");
    }

    @Test
    void shouldSendNoWriteAfterAReconnect() {
        connect(1L, token(10L, 0L, GITLAB, "first"));
        var gitlab = calls.ofWorkspace(1L);
        connect(1L, token(10L, 1L, "https://other.example.test", "second"));

        assertThatThrownBy(() -> write(gitlab, operation -> {})).isInstanceOf(ConnectionEndedException.class);

        assertThat(asked).isEmpty();
    }

    @Test
    void shouldReportTheStoredTokenThatGitLabRefuses() {
        connect(1L, token(10L, 0L, GITLAB, "stored"));
        doThrow(new IllegalStateException("the database is away"))
                .when(problems)
                .observeCredential(1L, grant(10L, 0L, "stored"), clock.instant(), true);
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThatThrownBy(() -> read(calls.ofWorkspace(1L)))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);

        verify(problems).observeCredential(1L, grant(10L, 0L, "stored"), clock.instant(), true);
        assertThat(asked).hasSize(1);
    }

    /** The recorder keeps a refusal that it recorded after this time. */
    @ParameterizedTest
    @ValueSource(ints = {200, 401})
    void shouldReportWhenTheCallBeganAndNotWhenGitLabAnswered(int status) {
        connect(1L, token(10L, 0L, GITLAB, "stored"));
        var began = clock.instant();
        answerTakes = Duration.ofSeconds(4);
        answers.add(answer(HttpStatus.valueOf(status), "{}").build());

        if (status == 200) read(calls.ofWorkspace(1L));
        else
            assertThatThrownBy(() -> read(calls.ofWorkspace(1L)))
                    .isInstanceOf(WebClientResponseException.Unauthorized.class);

        verify(problems).observeCredential(1L, grant(10L, 0L, "stored"), began, status == 401);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404})
    void shouldReportNothingWhenGitLabRefusesOneRead(int status) {
        connect(1L, token(10L, 0L, GITLAB, "stored"));
        answers.add(answer(HttpStatus.valueOf(status), "{}").build());

        assertThatThrownBy(() -> read(calls.ofWorkspace(1L))).isInstanceOf(WebClientResponseException.class);

        verifyNoInteractions(problems);
        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldRecordNothingAboutTheStoredTokenAfterARestore() {
        var stored = token(10L, 0L, GITLAB, "restored");
        connections.connect(1L, stored);
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThatThrownBy(() -> read(calls.afterRestore(1L, source(10L, 0L, GITLAB, "restored"))))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);

        assertThat(asked).hasSize(1).first().asString().contains("restored");
        assertThat(connections.recorded()).isFalse();
        verifyNoInteractions(problems);
    }

    @Test
    void shouldSendNothingAfterARestoreWhenTheConnectionThatWasReadHasEnded() {
        connections.connect(1L, token(10L, 1L, GITLAB, "reconnected"));

        assertThatThrownBy(() -> read(calls.afterRestore(1L, source(10L, 0L, GITLAB, "restored"))))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(asked).isEmpty();
    }

    @Test
    void shouldReportNothingAboutATokenThatNoConnectionStores() {
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThatThrownBy(() -> read(calls.ofToken(GITLAB, "new")))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);

        verifyNoInteractions(problems);
    }

    private static void write(GitLabCalls.Access gitlab, ProviderWriteGuard guard) {
        gitlab.send(
                LONGEST,
                guard,
                "note",
                HttpMethod.POST,
                Map.of("body", "text"),
                String.class,
                "/projects/{id}/notes",
                7);
    }

    private static String read(GitLabCalls.Access gitlab) {
        String body = gitlab.read(LONGEST, String.class, "/projects/{id}", 7).getBody();
        assertThat(body).isNotNull();
        return body;
    }

    private void connect(long workspaceId, Row access) {
        connections.connect(workspaceId, access);
    }

    private static Row token(long connectionId, long lifecycleGeneration, String serverUrl, String token) {
        return new Row(source(connectionId, lifecycleGeneration, serverUrl, token), new BearerToken(token, null));
    }

    private static ActiveConnection source(
            long connectionId, long lifecycleGeneration, String serverUrl, String token) {
        return ActiveConnectionFixtures.withGrant(
                ActiveConnectionFixtures.gitLab(connectionId, 41L, serverUrl),
                grant(connectionId, lifecycleGeneration, token));
    }

    private static ConnectionFencingToken grant(long connectionId, long lifecycleGeneration, String token) {
        return new ConnectionFencingToken(connectionId, IntegrationKind.GITLAB, lifecycleGeneration, token.hashCode());
    }

    private static ClientResponse.Builder generalLimit(Instant reset) {
        return answer(HttpStatus.TOO_MANY_REQUESTS, "Retry later")
                .header("RateLimit-Limit", "2000")
                .header("RateLimit-Remaining", "0")
                .header("RateLimit-Reset", Long.toString(reset.getEpochSecond()));
    }

    private static ClientResponse.Builder answer(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body(body);
    }
}
