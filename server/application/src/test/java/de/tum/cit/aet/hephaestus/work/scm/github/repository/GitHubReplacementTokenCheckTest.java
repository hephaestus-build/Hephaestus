package de.tum.cit.aet.hephaestus.work.scm.github.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery.MonitoredRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

class GitHubReplacementTokenCheckTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 41L;
    private static final String TOKEN = "synthetic-replacement-token";
    private static final String ACCOUNT_ONLY = "{\"data\":{\"viewer\":{\"databaseId\":5}}}";
    /** GitHub's answer for a repository that the token cannot read: an error beside the account. */
    private static final String UNREADABLE = """
            {"data":{"viewer":{"databaseId":5},"r0":null},
             "errors":[{"type":"NOT_FOUND","path":["r0"],"message":"Could not resolve to a Repository"}]}
            """;

    private static final String ANOTHER_REPOSITORY =
            "{\"data\":{\"viewer\":{\"databaseId\":5},\"r0\":{\"databaseId\":99}}}";

    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final GitHubSyncProperties properties = mock(GitHubSyncProperties.class);
    private final RepositoryMonitorQuery monitors = mock(RepositoryMonitorQuery.class);
    private final AtomicInteger requests = new AtomicInteger();
    private final GitHubRepositorySyncService repositorySync = mock(GitHubRepositorySyncService.class);
    private final GitHubReplacementTokenCheck check =
            new GitHubReplacementTokenCheck(clients, properties, monitors, repositorySync);

    private static MonitoredRepository project(long nativeId) {
        return new MonitoredRepository("org/project", nativeId);
    }

    private void answers(List<MonitoredRepository> monitored, HttpStatus status, String... bodies) {
        Deque<String> script = new ArrayDeque<>(Arrays.asList(bodies));
        lenient().when(monitors.available(WORKSPACE_ID)).thenReturn(monitored);
        lenient().when(clients.isCircuitClosed()).thenReturn(true);
        lenient().when(properties.graphqlTimeout()).thenReturn(Duration.ofSeconds(5));
        lenient()
                .when(clients.withToken(TOKEN))
                .thenReturn(HttpGraphQlClient.builder(WebClient.builder().exchangeFunction(request -> {
                            requests.incrementAndGet();
                            return Mono.just(ClientResponse.create(status)
                                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                    .body(script.removeFirst())
                                    .build());
                        }))
                        .url("https://api.github.com/graphql")
                        .build());
    }

    private void requireAccess(String serverUrl) {
        check.requireAccess(
                new IntegrationRef(IntegrationKind.GITHUB, WORKSPACE_ID, "pat", 11L), serverUrl, null, TOKEN);
    }

    private void assertRefused(HttpStatusCode status, String reason) {
        assertThatThrownBy(() -> requireAccess("https://github.com"))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(status);
                    assertThat(refused.getReason()).contains(reason).doesNotContain(TOKEN);
                });
    }

    @Test
    void shouldAcceptATokenThatReadsOneOfTheRepositories() {
        answers(List.of(new MonitoredRepository("org/deleted", 9100L), project(9101L)), HttpStatus.OK, """
                {"data":{"viewer":{"databaseId":5},"r0":null,"r1":{"databaseId":9101}},
                 "errors":[{"type":"NOT_FOUND","path":["r0"],"message":"Could not resolve to a Repository"}]}
                """);

        assertThatCode(() -> requireAccess("https://github.com")).doesNotThrowAnyException();
        assertThat(requests).hasValue(1);
    }

    @Test
    void shouldRefuseATokenThatReadsNoneOfTheRepositories() {
        answers(List.of(project(9101L)), HttpStatus.OK, UNREADABLE);

        assertRefused(HttpStatus.UNPROCESSABLE_CONTENT, "reads none of the repositories");
    }

    /** A workspace whose repositories are all gone, or that has none yet, still gets a working token. */
    @Test
    void shouldAskOnlyForTheAccountWhenNoRepositoryIsAvailable() {
        answers(List.of(), HttpStatus.OK, ACCOUNT_ONLY);

        assertThatCode(() -> requireAccess("https://github.com")).doesNotThrowAnyException();
    }

    @Test
    void shouldAskForTheNextRepositoriesWhenTheTokenReadsNoneOfTheFirst() {
        var monitored = IntStream.rangeClosed(0, GitHubReplacementTokenCheck.BATCH)
                .mapToObj(index -> new MonitoredRepository("org/project-" + index, 9051L + index))
                .toList();
        answers(monitored, HttpStatus.OK, UNREADABLE, """
                {"data":{"viewer":{"databaseId":5},"r0":{"databaseId":9101}}}
                """);

        assertThatCode(() -> requireAccess("https://github.com")).doesNotThrowAnyException();
        assertThat(requests).hasValue(2);
    }

    @Test
    void shouldSayThatGitHubRefusesTheToken() {
        answers(List.of(project(9101L)), HttpStatus.UNAUTHORIZED, "{\"message\":\"Bad credentials\"}");

        assertRefused(HttpStatus.UNPROCESSABLE_CONTENT, "GitHub does not accept this token");
    }

    /** An outage or a spent rate limit says nothing about the token, so it must not read as a refusal. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"data\":null,\"errors\":[{\"type\":\"RATE_LIMITED\",\"message\":\"API rate limit exceeded\"}]}",
                "{\"data\":{\"viewer\":null}}",
                "{\"data\":{\"viewer\":{\"databaseId\":5},\"r0\":null},\"errors\":[{\"path\":[\"r0\"],\"message\":\"Something went wrong\"}]}"
            })
    void shouldNotBlameTheTokenWhenGitHubDoesNotAnswer(String body) {
        answers(List.of(project(9101L)), HttpStatus.OK, body);

        assertRefused(HttpStatus.BAD_GATEWAY, "GitHub did not confirm this token");
    }

    @Test
    void shouldNotBlameTheTokenWhenGitHubFails() {
        answers(List.of(project(9101L)), HttpStatus.SERVICE_UNAVAILABLE, "{}");

        assertRefused(HttpStatus.BAD_GATEWAY, "GitHub did not confirm this token");
    }

    /** Another repository took the old name of the moved one, and the token reads only that other one. */
    @Test
    void shouldRefuseATokenThatReadsOnlyARepositoryThatTookTheNameOfAMovedOne() {
        answers(List.of(project(42L)), HttpStatus.OK, ANOTHER_REPOSITORY);
        when(repositorySync.resolveRepositoryNameById(TOKEN, 42L))
                .thenThrow(new RepositoryNotFoundOnGitProviderException("42"));

        assertRefused(HttpStatus.UNPROCESSABLE_CONTENT, "reads none of the repositories");
    }

    @Test
    void shouldAcceptATokenThatReadsTheMovedRepositoryByItsId() {
        answers(List.of(project(42L)), HttpStatus.OK, ANOTHER_REPOSITORY);
        when(repositorySync.resolveRepositoryNameById(TOKEN, 42L)).thenReturn("org/moved");

        assertThatCode(() -> requireAccess("https://github.com")).doesNotThrowAnyException();
    }

    @Test
    void shouldNotBlameTheTokenWhenGitHubDoesNotAnswerAboutTheMovedRepository() {
        answers(List.of(project(42L)), HttpStatus.OK, ANOTHER_REPOSITORY);
        when(repositorySync.resolveRepositoryNameById(TOKEN, 42L)).thenThrow(new IllegalStateException("incomplete"));

        assertRefused(HttpStatus.BAD_GATEWAY, "GitHub did not confirm this token");
    }

    /** The breaker admits three calls after an outage. A check that takes one and reports nothing blocks sync. */
    @Test
    void shouldLeaveThePermitsAfterAnOutageToSync() {
        var breaker = CircuitBreaker.of(
                "github",
                CircuitBreakerConfig.custom()
                        .permittedNumberOfCallsInHalfOpenState(1)
                        .build());
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
        answers(List.of(project(9101L)), HttpStatus.OK, UNREADABLE);
        lenient()
                .doAnswer(call -> {
                    breaker.acquirePermission();
                    return null;
                })
                .when(clients)
                .acquirePermission();

        assertRefused(HttpStatus.UNPROCESSABLE_CONTENT, "reads none of the repositories");

        assertThat(breaker.tryAcquirePermission()).isTrue();
    }

    @Test
    void shouldSendNoTokenWhileGitHubIsKnownToBeDown() {
        answers(List.of(project(9101L)), HttpStatus.OK);
        when(clients.isCircuitClosed()).thenReturn(false);

        assertRefused(HttpStatus.BAD_GATEWAY, "GitHub did not confirm this token");
        assertThat(requests).hasValue(0);
    }

    @Test
    void shouldNotSendATokenForAnotherServerToGitHub() {
        assertThatThrownBy(() -> requireAccess("https://github.enterprise.example.test"))
                .isInstanceOf(ResponseStatusException.class);

        verify(clients, never()).withToken(anyString());
    }
}
