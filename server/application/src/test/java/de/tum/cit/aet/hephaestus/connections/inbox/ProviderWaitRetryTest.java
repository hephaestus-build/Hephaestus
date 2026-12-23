package de.tum.cit.aet.hephaestus.connections.inbox;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlThrottle;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/** What the inbox does with the failures that the provider clients raise while a provider asks to wait. */
class ProviderWaitRetryTest extends BaseUnitTest {

    private static final int MAX_ATTEMPTS =
            ProviderEventConsumerPropertiesFixture.defaults().poison().maxAttempts();

    private final ProviderEventStore store = mock(ProviderEventStore.class);
    private final ProviderEventErrorHandler handler = new ProviderEventErrorHandler(
            ProviderEventConsumerPropertiesFixture.defaults(), new SimpleMeterRegistry(), store, Clock.systemUTC());

    @Test
    void shouldKeepTheEventWhenTheProviderLimitOutlastsTheBudget() {
        handler.handleFailure(atTheBudget(), longRateLimit());

        assertRetriedWithoutCounting();
    }

    @ParameterizedTest
    @MethodSource("limitsOfFortyMinutes")
    void shouldNotRetryBeforeTheTimeThatTheProviderNames(Throwable limit) {
        handler.handleFailure(claimed(1, 0), limit);

        var delay = ArgumentCaptor.forClass(Duration.class);
        verify(store).retry(eq(1L), eq(1), delay.capture(), eq(ProviderEventStore.RetryKind.TRANSIENT));
        // The test itself uses a part of the 40 minutes, and the first backoff adds at most 2 seconds.
        assertThat(delay.getValue()).isBetween(Duration.ofMinutes(39), Duration.ofMinutes(41));
    }

    private static Stream<Named<Throwable>> limitsOfFortyMinutes() {
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "2400");
        return Stream.of(
                Named.of("a GraphQL read", longRateLimit()),
                Named.of(
                        "a REST call",
                        new IllegalStateException(WebClientResponseException.create(
                                429, "Too Many Requests", headers, new byte[0], StandardCharsets.UTF_8))));
    }

    @Test
    void shouldKeepTheEventWhenTheProviderDoesNotAnswerInTime() {
        var client = HttpGraphQlClient.builder(WebClient.builder()
                        .baseUrl("https://gitlab.example.com/api/graphql")
                        .exchangeFunction(request -> Mono.never())
                        .build())
                .build();

        handler.handleFailure(
                atTheBudget(),
                failureOf(() -> ScmGraphQlRead.execute(client.document("query { id }"), Duration.ofMillis(50))));

        assertRetriedWithoutCounting();
    }

    @ParameterizedTest
    @CsvSource({"INTERNAL_ERROR, failed, false", "OTHER, timed out, true"})
    void shouldWaitForGitLabToAnswerTheUserRead(String code, String message, boolean partial) {
        handler.handleFailure(atTheBudget(), userReadFailure(code, message, partial));
        assertRetriedWithoutCounting();
    }

    /** An event of a project outside the stored path of the group asks for the group first. */
    @ParameterizedTest
    @MethodSource("gitLabWithoutAnAnswer")
    void shouldWaitForGitLabToAnswerTheGroupRead(HttpGraphQlClient client) {
        handler.handleFailure(atTheBudget(), groupReadFailure(client));

        assertRetriedWithoutCounting();
    }

    private static Stream<Named<HttpGraphQlClient>> gitLabWithoutAnAnswer() {
        return Stream.of(
                Named.of("a limit of forty minutes", limitedClient()),
                Named.of(
                        "an outage",
                        client(request -> Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                                .build()))),
                Named.of("no answer in time", client(request -> Mono.never())));
    }

    private static Throwable groupReadFailure(HttpGraphQlClient client) {
        var links = mock(GitLabOrganizationLinkService.class);
        when(links.connectedGroup(3L)).thenReturn(Optional.of(gitLab(7L, 42L, "https://gitlab.example.com")));
        var clients = mock(GitLabGraphQlClientProvider.class);
        when(clients.forScope(3L)).thenReturn(client);
        var settings = mock(GitLabSyncProperties.class);
        when(settings.graphqlTimeout()).thenReturn(Duration.ofMillis(500));
        var teams = new GitLabTeamSyncService(
                mock(), mock(), mock(), clients, mock(), mock(), mock(), links, settings, mock(), mock(), null);
        return failureOf(() -> teams.refreshGroupPath(3L));
    }

    private static HttpGraphQlClient client(ExchangeFunction gitLab) {
        return HttpGraphQlClient.builder(WebClient.builder()
                        .baseUrl("https://gitlab.example.com/api/graphql")
                        .exchangeFunction(gitLab)
                        .build())
                .documentSource(name -> Mono.just("query { id }"))
                .build();
    }

    private static Throwable userReadFailure(String code, String message, boolean partial) {
        var error = mock(ResponseError.class);
        when(error.getExtensions()).thenReturn(Map.of("code", code));
        when(error.getMessage()).thenReturn(message);
        var response = mock(ClientGraphQlResponse.class);
        when(response.getErrors()).thenReturn(List.of(error));
        when(response.isValid()).thenReturn(partial);
        var clients = mock(GitLabGraphQlClientProvider.class);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(clients.forScope(eq(3L), any())).thenReturn(client);
        when(client.documentName(anyString())).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
        var settings = mock(GitLabSyncProperties.class);
        when(settings.graphqlTimeout()).thenReturn(Duration.ofSeconds(2));
        var beans = new StaticListableBeanFactory();
        beans.addBean("clients", clients);
        beans.addBean(
                "handler", new GitLabGraphQlResponseHandler(new GitLabExceptionClassifier(new SimpleMeterRegistry())));
        var users = new GitLabUserService(
                mock(),
                mock(),
                mock(),
                settings,
                beans.getBeanProvider(GitLabGraphQlClientProvider.class),
                beans.getBeanProvider(GitLabGraphQlResponseHandler.class));
        return failureOf(() -> users.fetchCanonicalUsers(3L, List.of(42L)));
    }

    /** GitLab's error can also be permanent, so it keeps its budget. */
    @Test
    void shouldEndTheEventWhenGitLabStillRefusesTheReadAfterItsTries() {
        handler.handleFailure(atTheBudget(), userReadFailure("FORBIDDEN", "denied", true));

        verify(store).dead(1L, 1, GitLabSyncException.class.getName(), Duration.ZERO);
        verify(store, never()).retry(anyLong(), anyInt(), any(Duration.class), any(ProviderEventStore.RetryKind.class));
    }

    @Test
    void shouldEndTheEventWhenItsPayloadIsUnreadableDuringAnOutage() {
        handler.handleFailure(claimed(1, 0), new PayloadParsingException("invalid JSON", longRateLimit()));

        verify(store).dead(eq(1L), eq(1), anyString(), any(Duration.class));
        verify(store, never())
                .retry(anyLong(), anyInt(), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
    }

    @Test
    void shouldEndTheEventWhenItStillFailsAfterTheOutage() {
        // Fifty waits for the provider counted nothing; nine failures of the event itself did.
        handler.handleFailure(claimed(60, MAX_ATTEMPTS - 1), new IllegalStateException("not about the provider"));

        verify(store).dead(1L, 1, IllegalStateException.class.getName(), Duration.ZERO);
    }

    private void assertRetriedWithoutCounting() {
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    private static Throwable longRateLimit() {
        return failureOf(() -> ScmGraphQlRead.execute(limitedClient().document("query { id }"), Duration.ofSeconds(5)));
    }

    private static HttpGraphQlClient limitedClient() {
        var throttle = new ProviderGraphQlThrottle(Clock.systemUTC(), () -> {});
        return HttpGraphQlClient.builder(WebClient.builder()
                        .baseUrl("https://gitlab.example.com/api/graphql")
                        .filter(throttle.capture("caller"))
                        .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                                .header(HttpHeaders.RETRY_AFTER, "2400")
                                .build()))
                        .build())
                .interceptor(throttle)
                .documentSource(name -> Mono.just("query { id }"))
                .build();
    }

    private static Throwable failureOf(Runnable call) {
        return Objects.requireNonNull(catchThrowable(call::run));
    }

    /** One more counted failure ends this event. */
    private static ProviderEventStore.Claimed atTheBudget() {
        return claimed(MAX_ATTEMPTS, MAX_ATTEMPTS - 1);
    }

    private static ProviderEventStore.Claimed claimed(int attempt, int failures) {
        return new ProviderEventStore.Claimed(
                1L, 42L, ProviderEvents.event("gitlab.?connection.7.note", "{}"), attempt, failures, 1, null);
    }
}
