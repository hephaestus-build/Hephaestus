package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.reactive.ClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClientRequest;
import reactor.test.StepVerifier;

class GitHubGraphQlClientsTest extends AbstractGitHubCallsTest {
    private static final String QUERY = "query ReadThing { thing }";
    private static final String MUTATION = "mutation AddThing { addThing }";
    private static final String READ = "{\"data\":{\"thing\":\"a\"}}";
    private static final String LIMITED = "\"errors\":[{\"type\":\"RATE_LIMITED\",\"message\":\"limit\"}]}";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{ viewer { login } }",
                "query WrongName { viewer { login } }",
                "mutation GetRepositoryLabels { addThing }",
                "subscription GetRepositoryLabels { thing }",
                "query GetRepositoryLabels { thing } mutation Other { addThing }",
                "query GetRepositoryLabels { thing } query Other { thing }",
                "query GetRepositoryLabels {"
            })
    void shouldRefuseAnUnsafeDocumentBeforeTheCredentialOrTheExchange(String text) {
        var documents = mock(GitHubGraphQlModel.class);
        DocumentSource source = name -> Mono.just(text);
        when(documents.documents()).thenReturn(source);
        var clients = mock(GitHubGraphQlClients.class);
        var keys = mock(GitHubCredentials.class);
        var content = new GrantedGitHubContent(documents, clients, keys, mock(GitHubLimits.class), LONGEST, LONGEST);
        var grant = new Connection.Grant(new Connection(1L, 10L, IntegrationKind.GITHUB.path(), null), 1L, 1L);

        assertThat(content.read(
                        grant,
                        "GetRepositoryLabels",
                        new GitHubContent.Arguments(Map.of(), Map.of(), null),
                        GitHubContent.Waiter.SYNC))
                .isInstanceOf(GitHubContent.Failed.class);
        verifyNoInteractions(keys, clients);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../Read", "/Read", "nested/Read", "Read.graphql", "file:Read", "", "Read%2fother"})
    void shouldRejectPathsBeforeResolvingAFile(String name) {
        var model = mock(GitHubGraphQlModel.class);
        var client = mock(HttpGraphQlClient.class);
        var result = GitHubCallsFixture.content(model, client)
                .read(grant(), name, new GitHubContent.Arguments(Map.of(), Map.of(), null), GitHubContent.Waiter.SYNC);
        assertThat(result).isEqualTo(new GitHubContent.Failed(GitHubContent.Failure.INVALID));
        verifyNoInteractions(model, client);
    }

    private static Connection.Grant grant() {
        return new Connection.Grant(new Connection(1L, 10L, IntegrationKind.GITHUB.path(), null), 1L, 1L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", "missing", "zero", "large", "override"})
    void shouldCheckNamesRequiredVariablesAndPageBoundsBeforeTheCredential(String problem) {
        var model = mock(GitHubGraphQlModel.class);
        when(model.documents())
                .thenReturn(name ->
                        Mono.just("query Read($name:String!, $first:Int!, $after:String) { viewer { login } }"));
        var clients = mock(GitHubGraphQlClients.class);
        var keys = mock(GitHubCredentials.class);
        var content = new GrantedGitHubContent(model, clients, keys, mock(GitHubLimits.class), LONGEST, LONGEST);
        Map<String, String> names = switch (problem) {
            case "unknown" -> Map.of("name", "repo", "other", "ignored");
            case "missing" -> Map.of();
            case "override" -> Map.of("name", "repo", "first", "200");
            default -> Map.of("name", "repo");
        };
        var first = new GitHubContent.Page(problem.equals("zero") ? 0 : problem.equals("large") ? 101 : 100, true);
        assertThat(content.read(
                        grant(),
                        "Read",
                        new GitHubContent.Arguments(names, Map.of(), first),
                        GitHubContent.Waiter.SYNC))
                .isEqualTo(new GitHubContent.Failed(GitHubContent.Failure.INVALID));
        verifyNoInteractions(keys, clients);
    }

    @ParameterizedTest
    @CsvSource({
        "false,100,10,100",
        "true,100,500,100",
        "true,100,100,50",
        "true,100,99,25",
        "true,25,100,12",
        "true,25,20,6"
    })
    void shouldSendOnePageOfTheRequestedSize(boolean adaptive, int start, int left, int expected) {
        var model = mock(GitHubGraphQlModel.class);
        when(model.documents()).thenReturn(name -> Mono.just("query Read($first:Int!) { viewer { login } }"));
        var clients = mock(GitHubGraphQlClients.class);
        var keys = mock(GitHubCredentials.class);
        var limits = mock(GitHubLimits.class);
        var client = mock(HttpGraphQlClient.class);
        var page = mock(RequestSpec.class);
        var bound = new GitHubGraphQlClients.Bound(client, "quota");
        when(clients.bound(eq(LONGEST), any(), isNull(), isNull())).thenReturn(bound);
        if (adaptive)
            when(limits.latest("quota", GitHubLimits.Count.GRAPHQL))
                    .thenReturn(Optional.of(new RateLimitSnapshot(5000, left, null, Instant.now(), null)));
        when(client.document(anyString())).thenReturn(page);
        when(page.variables(Map.of("first", expected))).thenReturn(page);
        when(page.execute()).thenReturn(Mono.error(new TimeoutException()));
        var content = new GrantedGitHubContent(model, clients, keys, limits, LONGEST, LONGEST.multipliedBy(2));
        var args = new GitHubContent.Arguments(Map.of(), Map.of(), new GitHubContent.Page(start, adaptive));
        assertThat(content.read(grant(), "Read", args, GitHubContent.Waiter.SYNC))
                .isEqualTo(new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE));
        verify(page).execute();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSendNoSecondPageAfterAReconnectOrAKeyChange(boolean reconnect) {
        var row = token(10L, 0L, "fixture");
        connect(1L, row);
        var grant = new Connection.Grant(
                new Connection(1L, 10L, IntegrationKind.GITHUB.path(), null),
                0L,
                row.fence().credentialGeneration());
        var model = mock(GitHubGraphQlModel.class);
        when(model.mapper()).thenReturn(GitHubCallsFixture.NO_MODEL.mapper());
        when(model.documents())
                .thenReturn(name -> Mono.just("query " + name + "($after: String) { repository { databaseId } }"));
        var keys = new GitHubCredentials(connections, mock(InstallationTokens.class), problems);
        var limits = GitHubCallsFixture.limits(clock);
        var clients = new GitHubGraphQlClients(
                keys,
                limits,
                ProviderReadsFixture.withoutWaits(),
                new GraphQlMutations(),
                model,
                GitHubCallsFixture.client((request, next) -> {
                    addresses.add(request.url().toString());
                    return Mono.just(answer(HttpStatus.OK, READ).build());
                }));
        var content = new GrantedGitHubContent(model, clients, keys, limits, LONGEST, LONGEST);
        assertThat(content.read(
                        grant,
                        "GetRepositoryLabels",
                        new GitHubContent.Arguments(Map.of(), Map.of(), null),
                        GitHubContent.Waiter.SYNC))
                .isInstanceOf(GitHubContent.Data.class);

        connect(1L, reconnect ? token(10L, 1L, "fixture") : token(10L, 0L, "replacement"));

        assertThat(content.read(
                        grant,
                        "GetRepositoryLabels",
                        new GitHubContent.Arguments(Map.of("after", "next"), Map.of(), null),
                        GitHubContent.Waiter.SYNC))
                .isEqualTo(new GitHubContent.Failed(GitHubContent.Failure.ENDED));
        assertThat(addresses).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"interrupt", "throttle", "empty"})
    void shouldStopOnAnInterruptALongThrottleOrAnEmptyResponse(String stop) {
        boolean interrupt = stop.equals("interrupt");
        boolean throttle = stop.equals("throttle");
        var model = mock(GitHubGraphQlModel.class);
        when(model.documents())
                .thenReturn(name -> Mono.just("query " + name + "($after: String) { repository { databaseId } }"));
        var client = mock(HttpGraphQlClient.class);
        var page = mock(RequestSpec.class);
        if (!interrupt) {
            when(client.document(anyString())).thenReturn(page);
            when(page.variables(any())).thenReturn(page);
        }
        var until = Instant.now().plusSeconds(300);
        if (!interrupt)
            when(page.execute()).thenReturn(throttle ? Mono.error(new ThrottleException(until)) : Mono.empty());
        var content = GitHubCallsFixture.content(model, client);
        var grant = new Connection.Grant(new Connection(1L, 10L, IntegrationKind.GITHUB.path(), null), 1L, 1L);

        try {
            if (interrupt) Thread.currentThread().interrupt();
            var answer = content.read(
                    grant,
                    "GetRepositoryLabels",
                    new GitHubContent.Arguments(Map.of(), Map.of(), null),
                    GitHubContent.Waiter.SYNC);
            assertThat(Thread.currentThread().isInterrupted()).isEqualTo(interrupt);
            assertThat(answer)
                    .isEqualTo(new GitHubContent.Failed(
                            throttle ? new GitHubContent.Wait(until) : GitHubContent.Failure.UNAVAILABLE));
        } finally {
            Thread.interrupted();
        }
        verify(page, times(interrupt ? 0 : 1)).execute();
    }

    @ParameterizedTest
    @EnumSource(GitHubContent.Waiter.class)
    void shouldReplayAShortThrottleOnlyOnceWithTheExtendedDeadline(GitHubContent.Waiter waiter) {
        var model = mock(GitHubGraphQlModel.class);
        when(model.documents()).thenReturn(name -> Mono.just("query Read { viewer { login } }"));
        var clients = mock(GitHubGraphQlClients.class);
        var keys = mock(GitHubCredentials.class);
        var client = mock(HttpGraphQlClient.class);
        var page = mock(RequestSpec.class);
        var extended = LONGEST.multipliedBy(2);
        when(clients.bound(eq(extended), any(), isNull(), isNull()))
                .thenReturn(new GitHubGraphQlClients.Bound(client, "quota"));
        when(client.document(anyString())).thenReturn(page);
        when(page.variables(any())).thenReturn(page);
        var until = Instant.now();
        when(page.execute()).thenReturn(Mono.error(new ThrottleException(until)));
        var content = new GrantedGitHubContent(model, clients, keys, mock(GitHubLimits.class), LONGEST, extended);
        var args = new GitHubContent.Arguments(Map.of(), Map.of(), null, GitHubContent.Timeout.EXTENDED);
        assertThat(content.read(grant(), "Read", args, waiter))
                .isEqualTo(new GitHubContent.Failed(new GitHubContent.Wait(until)));
        verify(page, times(2)).execute();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReturnTheInboxAnswerOrDeadlineWithoutSleeping(boolean throttle) {
        var model = mock(GitHubGraphQlModel.class);
        when(model.documents()).thenReturn(name -> Mono.just("query Read { viewer { login } }"));
        var clients = mock(GitHubGraphQlClients.class);
        var keys = mock(GitHubCredentials.class);
        var client = mock(HttpGraphQlClient.class);
        var limits = mock(GitHubLimits.class);
        var page = mock(RequestSpec.class);
        var extended = LONGEST.multipliedBy(2);
        when(clients.bound(eq(extended), any(), isNull(), isNull()))
                .thenReturn(new GitHubGraphQlClients.Bound(client, "quota"));
        when(client.document(anyString())).thenReturn(page);
        when(page.variables(any())).thenReturn(page);
        var until = Instant.now().plusSeconds(300);
        if (throttle) {
            when(page.execute()).thenReturn(Mono.error(new ThrottleException(until)));
        } else {
            var response = mock(ClientGraphQlResponse.class);
            when(response.isValid()).thenReturn(true);
            when(response.getData()).thenReturn(Map.of("value", 1));
            when(page.execute()).thenReturn(Mono.just(response));
            when(model.mapper()).thenReturn(GitHubCallsFixture.NO_MODEL.mapper());
            when(limits.latest("quota", GitHubLimits.Count.GRAPHQL))
                    .thenReturn(Optional.of(new RateLimitSnapshot(5000, 10, until, Instant.now(), null)));
        }
        var content = new GrantedGitHubContent(model, clients, keys, limits, LONGEST, extended);
        var args = new GitHubContent.Arguments(Map.of(), Map.of(), null, GitHubContent.Timeout.EXTENDED);
        var answer = assertTimeoutPreemptively(
                Duration.ofSeconds(3), () -> content.read(grant(), "Read", args, GitHubContent.Waiter.INBOX));
        if (throttle) assertThat(answer).isEqualTo(new GitHubContent.Failed(new GitHubContent.Wait(until)));
        else assertThat(answer).isInstanceOf(GitHubContent.Data.class);
        verify(page).execute();
    }

    @Test
    void shouldReadGitHubWithTheTokenOfTheConnection() {
        connect(1L, token(10L, 0L, "stored"));
        answers.add(answer(HttpStatus.OK, READ).build());

        assertThat(run(calls.ofWorkspace(1L).graphQl(LONGEST), QUERY).<Object>getData())
                .hasToString("{thing=a}");

        assertThat(asked).containsExactly("stored");
        assertThat(addresses).containsExactly("https://api.github.com/graphql");
    }

    @Test
    void shouldMintAgainWhenGitHubRefusesAnInstallationTokenAndReportNothing() {
        connect(1L, app(10L));
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        run(calls.ofWorkspace(1L).graphQl(LONGEST), QUERY);

        assertThat(asked).containsExactly("minted-1", "minted-2");
        verifyNoInteractions(problems);
    }

    @Test
    void shouldEndTheReadWhenGitHubRefusesTheNewTokenToo() {
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        var failure = failureOf(calls.ofInstallation(INSTALLATION).graphQl(LONGEST), QUERY);

        assertThat(failure).hasCauseInstanceOf(WebClientResponseException.Unauthorized.class);
        assertThat(asked).containsExactly("minted-1", "minted-2");
    }

    @Test
    void shouldReportTheStoredTokenThatGitHubRefuses() {
        connect(1L, token(10L, 0L, "stored"));
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        var failure = failureOf(calls.ofWorkspace(1L).graphQl(LONGEST), QUERY);

        assertThat(failure).hasCauseInstanceOf(WebClientResponseException.Unauthorized.class);
        assertThat(asked).containsExactly("stored");
        verify(problems).observeCredential(eq(1L), eq(token(10L, 0L, "stored").fence()), any(Instant.class), eq(true));
    }

    @Test
    void shouldReportNothingWhenGitHubRefusesOnlyTheRead() {
        connect(1L, token(10L, 0L, "stored"));
        answers.add(answer(HttpStatus.FORBIDDEN, "{\"message\":\"Resource not accessible\"}")
                .build());

        failureOf(calls.ofWorkspace(1L).graphQl(LONGEST), QUERY);

        verifyNoInteractions(problems);
    }

    @Test
    void shouldReadTheNextPageWithARenewedTokenAndSendNothingAfterAReconnect() {
        connect(1L, token(10L, 0L, "first"));
        var github = calls.ofWorkspace(1L).graphQl(LONGEST);
        run(github, QUERY);
        connect(1L, token(10L, 0L, "renewed"));
        run(github, QUERY);
        connect(1L, token(10L, 1L, "of the new connection"));

        assertThat(failureOf(github, QUERY)).hasCauseInstanceOf(ConnectionEndedException.class);
        assertThat(asked).containsExactly("first", "renewed");
    }

    @Test
    void shouldGiveAClientAfterAnOutageWhileMinting() {
        connect(1L, app(10L));
        failedMints = 2;

        run(calls.ofWorkspace(1L).graphQl(LONGEST), QUERY);

        assertThat(asked).containsExactly("minted-3");
    }

    @Test
    void shouldAskOnceForTheTokenOfAWriter() {
        connect(1L, app(10L));
        failedMints = 1;
        var github = calls.ofWorkspace(1L);

        assertThatThrownBy(() -> github.graphQl(LONGEST, operation -> {})).isInstanceOf(IllegalStateException.class);

        assertThat(mints).isEqualTo(1);
    }

    @Test
    void shouldAskOnceWhenGitHubRefusesTheKeyOfTheApp() {
        connect(1L, app(10L));
        mintStatus = HttpStatus.UNAUTHORIZED;
        var github = calls.ofWorkspace(1L);

        assertThatThrownBy(() -> github.graphQl(LONGEST))
                .hasRootCauseInstanceOf(WebClientResponseException.Unauthorized.class);

        assertThat(mints).isEqualTo(1);
    }

    @Test
    void shouldGiveNoClientForAConnectionThatHasEndedSinceTheCallerReadIt() {
        var read = token(10L, 0L, "first").fence();
        connect(1L, token(10L, 1L, "of the new connection"));
        var github = calls.ofWorkspace(1L, read);

        assertThatThrownBy(() -> github.graphQl(LONGEST)).isInstanceOf(ConnectionEndedException.class);
    }

    @Test
    void shouldGiveNoClientWithoutAGitHubCredential() {
        connect(
                2L,
                new Row(
                        ActiveConnectionFixtures.gitLab(11L, 41L, "https://gitlab.example.test"),
                        new BearerToken("stored", null)));
        connect(3L, new Row(ActiveConnectionFixtures.gitHubApp(12L, null), null));

        for (long workspace : new long[] {1L, 2L}) {
            assertThatThrownBy(() -> calls.ofWorkspace(workspace)).isInstanceOf(IllegalStateException.class);
        }
        var access = calls.ofWorkspace(3L);
        assertThatThrownBy(() -> access.graphQl(LONGEST)).isInstanceOf(IllegalStateException.class);
        assertThat(mints).isZero();
    }

    @Test
    void shouldRepeatAReadAfterAnOutageAndGiveUpAfterTheThirdAttempt() {
        var github = calls.ofToken("token").graphQl(LONGEST);
        for (int attempt = 0; attempt < 2; attempt++) {
            answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());
        }
        run(github, QUERY);
        assertThat(asked).hasSize(3);

        for (int attempt = 0; attempt < 4; attempt++) {
            answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());
        }
        assertThat(failureOf(github, QUERY)).hasCauseInstanceOf(WebClientResponseException.BadGateway.class);
        assertThat(asked).hasSize(6);
        assertThat(received()).isZero();
    }

    /** The three forms in which GitHub refuses a call for a limit, and the calls that must then wait. */
    private enum Limit {
        SPENT_COUNT(HttpStatus.OK, "{" + LIMITED, "X-RateLimit-Remaining", "0", false),
        SECONDARY(HttpStatus.FORBIDDEN, "{\"message\":\"secondary rate limit\"}", HttpHeaders.RETRY_AFTER, "600", true),
        SECONDARY_IN_AN_ANSWER(HttpStatus.OK, "{" + LIMITED, HttpHeaders.RETRY_AFTER, "600", true);

        private final HttpStatus status;
        private final String body;
        private final String header;
        private final String value;
        private final boolean holdsRest;

        Limit(HttpStatus status, String body, String header, String value, boolean holdsRest) {
            this.status = status;
            this.body = body;
            this.header = header;
            this.value = value;
            this.holdsRest = holdsRest;
        }

        ClientResponse answer(Instant until) {
            return AbstractGitHubCallsTest.answer(status, body)
                    .header(header, value)
                    .header("X-RateLimit-Reset", Long.toString(until.getEpochSecond()))
                    .header("X-RateLimit-Resource", "graphql")
                    .build();
        }
    }

    @ParameterizedTest
    @EnumSource
    void shouldSendNothingUntilTheTimeThatGitHubNames(Limit limit) {
        Instant until = clock.instant().plusSeconds(600);
        answers.add(limit.answer(until));
        var access = calls.ofToken("token");
        var github = access.graphQl(LONGEST);

        assertThat(limitOf(failureOf(github, QUERY))).isEqualTo(until);
        assertThat(limitOf(failureOf(github, QUERY))).isEqualTo(until);
        assertThat(asked).hasSize(1);
        assertThat(received()).isEqualTo(1);

        var rest = catchThrowable(() -> access.read(LONGEST, String.class, "/user"));
        if (limit.holdsRest) assertThat(rest).isInstanceOf(ThrottleException.class);
        else assertThat(rest).isNull();

        clock.advance(Duration.ofMinutes(10));
        run(github, QUERY);
    }

    @Test
    void shouldEndAReadThatNamesALimitBesideItsDataUnlessTheCallerDecides() {
        String partly = "{\"data\":{\"thing\":\"a\"}," + LIMITED;
        var seen = new ArrayList<ProviderReply.Exchange>();
        answers.add(answer(HttpStatus.OK, partly)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());
        assertThat(limitOf(failureOf(calls.ofToken("one").graphQl(LONGEST), QUERY)))
                .isNotNull();

        answers.add(answer(HttpStatus.OK, partly)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());
        var deciding = calls.ofToken("other").graphQlAnswers(LONGEST, seen::add);
        assertThat(run(deciding, QUERY).<Object>getData()).hasToString("{thing=a}");
        assertThat(seen).singleElement().satisfies(exchange -> {
            assertThat(exchange.status()).isEqualTo(200);
            assertThat(exchange.headers()).containsEntry("retry-after", "60");
        });

        assertThat(limitOf(failureOf(deciding, QUERY))).isNotNull();
        assertThat(asked).containsExactly("one", "other");
    }

    @Test
    void shouldGiveTheWriterAnAnswerWithAValueAlsoBesideALimitAndHoldTheNextCall() {
        var github = calls.ofToken("token").graphQl(LONGEST, operation -> {});
        answers.add(answer(HttpStatus.OK, "{\"data\":{\"addThing\":\"a\"}," + LIMITED)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());

        assertThat(run(github, MUTATION).<Object>getData()).hasToString("{addThing=a}");

        assertThat(limitOf(failureOf(github, MUTATION))).isNotNull();
        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldFailAWriteThatALimitRefused() {
        var github = calls.ofToken("token").graphQl(LONGEST, operation -> {});
        answers.add(answer(HttpStatus.OK, "{\"data\":{\"addThing\":null}," + LIMITED)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());

        assertThat(limitOf(failureOf(github, MUTATION))).isNotNull();
    }

    /** The mutation may have written, so its writer must read GitHub before it writes again. */
    @Test
    void shouldGiveTheWriterAnErrorThatNamesNoLimitAlsoWhenItSpentTheLastCall() {
        var github = calls.ofToken("token").graphQl(LONGEST, operation -> {});
        Instant reset = clock.instant().plusSeconds(600);
        answers.add(answer(
                        HttpStatus.OK,
                        "{\"data\":{\"addThing\":null},\"errors\":[{\"message\":\"We couldn't respond in time.\"}]}")
                .header("X-RateLimit-Limit", "5000")
                .header("X-RateLimit-Remaining", "0")
                .header("X-RateLimit-Reset", Long.toString(reset.getEpochSecond()))
                .header("X-RateLimit-Resource", "graphql")
                .build());

        assertThat(run(github, MUTATION).getErrors())
                .singleElement()
                .satisfies(error -> assertThat(error.getMessage()).contains("respond in time"));

        assertThat(limitOf(failureOf(github, MUTATION)))
                .as("the next call waits")
                .isEqualTo(reset);
        assertThat(asked).hasSize(1);
    }

    /** An answer of this type reaches the client as an answer of GraphQL, although its status is a refusal. */
    @ParameterizedTest
    @CsvSource({"429, 5", "403, 0"})
    void shouldFailAWriteThatAStatusRefusedForALimit(int status, String remaining) {
        var github = calls.ofToken("token").graphQl(LONGEST, operation -> {});
        answers.add(ClientResponse.create(HttpStatus.valueOf(status))
                .header(HttpHeaders.CONTENT_TYPE, "application/graphql-response+json")
                .header("X-RateLimit-Remaining", remaining)
                .body("{\"errors\":[{\"message\":\"Retry later\"}]}")
                .build());

        assertThat(limitOf(failureOf(github, MUTATION))).isNotNull();
        assertThat(limitOf(failureOf(github, MUTATION))).isNotNull();
        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldSendAMutationOnceWhenNobodyKnowsWhetherItArrived() {
        var github = calls.ofToken("token").graphQl(LONGEST, operation -> {});
        answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());

        assertThat(failureOf(github, MUTATION)).hasCauseInstanceOf(WebClientResponseException.BadGateway.class);

        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldNotRepeatAMutationWithARefusedTokenButMintForTheNextOne() {
        var github = calls.ofInstallation(INSTALLATION).graphQl(LONGEST, operation -> {});
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThat(failureOf(github, MUTATION)).hasCauseInstanceOf(WebClientResponseException.Unauthorized.class);
        assertThat(asked).containsExactly("minted-1");

        run(github, MUTATION);
        assertThat(asked).containsExactly("minted-1", "minted-2");
    }

    @Test
    void shouldAskTheWriterLastAndSendNothingWhenItRefuses() {
        var held = new IllegalStateException("held");
        var operations = new ArrayList<String>();
        var github = calls.ofToken("token").graphQl(LONGEST, operation -> {
            operations.add(operation);
            throw held;
        });

        assertThatThrownBy(() -> github.document(MUTATION)
                        .operationName("AddThing")
                        .execute()
                        .block())
                .cause()
                .isSameAs(held);
        assertThat(operations).containsExactly("scm.graphql.AddThing");
        assertThat(asked).isEmpty();

        answers.add(answer(HttpStatus.FORBIDDEN, "{}")
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());
        failureOf(github, QUERY);
        failureOf(github, MUTATION);
        assertThat(operations).as("a write that waits asks nobody").hasSize(1);
    }

    @Test
    void shouldRefuseAMutationOfAClientThatOnlyReads() {
        assertThat(failureOf(calls.ofToken("token").graphQl(LONGEST), MUTATION))
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(failureOf(calls.ofToken("token").graphQlAnswers(LONGEST, _ -> {}), MUTATION))
                .hasCauseInstanceOf(IllegalStateException.class);

        assertThat(asked).isEmpty();
    }

    /** The time is longer than any that the server sets by itself, so a limit of the client below it would show. */
    @ParameterizedTest
    @ValueSource(strings = {QUERY, MUTATION})
    void shouldWaitAsLongAsTheCallerSaysAndNoLonger(String document) {
        var longest = Duration.ofSeconds(200);
        var sent = new ArrayList<ClientRequest>();
        var github = GitHubCallsFixture.over(
                        (request, _) -> {
                            sent.add(request);
                            return Mono.never();
                        },
                        "token")
                .ofToken("token")
                .graphQl(longest, operation -> {});

        StepVerifier.withVirtualTime(() -> github.document(document).execute())
                .expectSubscription()
                .expectNoEvent(longest.minusSeconds(1))
                .thenAwait(Duration.ofSeconds(2))
                .verifyErrorSatisfies(failure -> assertThat(failure).hasCauseInstanceOf(TimeoutException.class));

        var onTheWire = mock(HttpClientRequest.class);
        var transport = mock(ClientHttpRequest.class);
        when(transport.getNativeRequest()).thenReturn(onTheWire);
        Objects.requireNonNull(sent.getFirst().httpRequest()).accept(transport);
        verify(onTheWire).responseTimeout(longest);
    }

    @ParameterizedTest
    @ValueSource(strings = {QUERY, MUTATION})
    void shouldEndACallToAServerThatNeverAnswers(String document) throws Exception {
        try (var silent = new MockWebServer()) {
            silent.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("{\"data\":{}}")
                    .build());
            silent.start();
            var github = GitHubCallsFixture.over(
                            GitHubCallsFixture.answeredBy(silent.url("/").toString()), "token")
                    .ofToken("token");
            // The first call also starts the network of the JVM, which can take longer than the short limit.
            run(github.graphQl(LONGEST), QUERY);

            failureOf(github.graphQl(Duration.ofMillis(300), operation -> {}), document);

            assertThat(silent.takeRequest(10, TimeUnit.SECONDS)).isNotNull();
            assertThat(silent.takeRequest(10, TimeUnit.SECONDS)).isNotNull();
        }
    }

    @Test
    void shouldKnowTheCountOfAWorkspaceFromItsLastAnswer() {
        connect(1L, app(10L));
        assertThat(calls.limitOf(1L)).isEmpty();
        assertThat(mints).as("a look at the count mints no token").isZero();
        Instant reset = clock.instant().plusSeconds(1800);
        answers.add(answer(HttpStatus.OK, READ)
                .header("X-RateLimit-Limit", "12500")
                .header("X-RateLimit-Remaining", "4200")
                .header("X-RateLimit-Reset", Long.toString(reset.getEpochSecond()))
                .header("X-RateLimit-Resource", "graphql")
                .build());

        run(calls.ofWorkspace(1L).graphQl(LONGEST), QUERY);

        assertThat(calls.limitOf(1L, 10L)).isEqualTo(calls.limitOf(1L));
        assertThat(calls.limitOf(1L, 11L)).isEmpty();
        assertThat(calls.limitOf(1L)).hasValueSatisfying(count -> {
            assertThat(count.limit()).isEqualTo(12_500);
            assertThat(count.remaining()).isEqualTo(4200);
            assertThat(count.throttledUntil()).isNull();
        });

        answers.add(answer(HttpStatus.FORBIDDEN, "{}")
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());
        var rest = calls.ofWorkspace(1L);
        assertThatThrownBy(() -> rest.read(LONGEST, String.class, "/user")).isInstanceOf(ThrottleException.class);
        assertThat(calls.limitOf(1L))
                .map(RateLimitSnapshot::throttledUntil)
                .as("a secondary limit that a REST call met holds this count too")
                .contains(clock.instant().plusSeconds(60));
    }

    private static ClientGraphQlResponse run(HttpGraphQlClient github, String document) {
        return Objects.requireNonNull(github.document(document).execute().block(LONGEST));
    }

    private static Throwable failureOf(HttpGraphQlClient github, String document) {
        var failure = catchThrowable(() -> run(github, document));
        assertThat(failure).isInstanceOf(GraphQlTransportException.class);
        return failure;
    }

    private static @Nullable Instant limitOf(Throwable failure) {
        var limited = ProviderReply.causeOf(failure, ThrottleException.class);
        return limited == null ? null : limited.until();
    }
}
