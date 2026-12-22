package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A connection's GitLab webhook over HTTP through to the provider event inbox: the route credential decides, the exact bytes
 * GitLab sent are stored, and a rejected delivery is never stored. GitLab has no shared endpoint.
 */
class GitLabWebhookIngressIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private WebTestClient webTestClient;

    @MockitoSpyBean
    private ProviderEventReceiver publisher;

    @Autowired
    private GitLabWebhookSecretToken webhookSecretToken;

    @Value("${hephaestus.webhook.secret}")
    private String secret;

    private static final String ORIGIN = "https://gitlab.fixture.invalid";
    private static final UUID REGISTRATION = UUID.randomUUID();
    private static final UUID HOOK = UUID.randomUUID();
    private static final GitLabWebhookRoute ROUTE = route("course.fixture.invalid/workshop", null);

    private static GitLabWebhookRoute route(String groupPath, @Nullable Long projectId) {
        return new GitLabWebhookRoute(7L, 3L, ORIGIN, 42L, groupPath, REGISTRATION, HOOK, projectId);
    }

    private static final byte[] ROUTED_BODY =
            "{\"object_kind\":\"issue\",\"project\":{\"path_with_namespace\":\"course.fixture.invalid/workshop/demo\"}}"
                    .getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void forgetEarlierPublishes() {
        clearInvocations(publisher);
    }

    @Test
    void shouldHaveNoSharedEndpoint() {
        // Neither the instance secret nor a connection's own credential is accepted on the former shared path.
        GitLabWebhookSecretToken.Issued issued = webhookSecretToken.issue(ROUTE);
        for (String token : new String[] {secret, issued.token()}) {
            HttpStatusCode status = post(ROUTED_BODY, headers -> {
                headers.set("X-Gitlab-Event", "Issue Hook");
                headers.set("X-Gitlab-Token", token);
            });
            assertThat(status.is4xxClientError()).as("status %s", status).isTrue();
        }
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void shouldPublishOnTheConnectionSubjectOnlyWhatTheCredentialProves() {
        GitLabWebhookSecretToken.Issued issued = webhookSecretToken.issue(ROUTE);

        postToConnectionResponse(7L, issued, ROUTED_BODY, headers -> {
                    headers.set("X-Gitlab-Token", issued.token());
                    headers.set("X-Gitlab-Instance", ORIGIN);
                    headers.set("Hephaestus-Route-Workspace", "99");
                })
                .expectStatus()
                .isAccepted()
                .expectBody(String.class)
                .isEqualTo("{\"status\":\"ok\"}");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> published = ArgumentCaptor.forClass(Map.class);
        verify(publisher)
                .receive(
                        eq(IntegrationKind.GITLAB),
                        eq("gitlab.?connection.7.issue"),
                        any(),
                        published.capture(),
                        eq(ROUTED_BODY));
        assertThat(published.getValue())
                .containsEntry("Hephaestus-Route-Workspace", "3")
                .containsEntry("Hephaestus-Route-Group-Id", "42")
                .containsEntry("Hephaestus-Route-Group-Path", "course.fixture.invalid/workshop")
                .containsEntry("Hephaestus-Route-Origin", ORIGIN)
                .containsEntry("Hephaestus-Route-Registration", REGISTRATION.toString())
                .containsEntry("Hephaestus-Route-Hook", HOOK.toString())
                .doesNotContainKeys("Hephaestus-Route-Project-Id", "Hephaestus-Route-Lifecycle");
    }

    @Test
    void shouldStoreNothingWhenAProjectHookDeliversAnotherProject() {
        GitLabWebhookSecretToken.Issued issued =
                webhookSecretToken.issue(route("course.fixture.invalid/workshop", 7001L));
        byte[] foreign = "{\"object_kind\":\"issue\",\"project\":{\"id\":7002}}".getBytes(StandardCharsets.UTF_8);

        assertProblem(
                postToConnectionResponse(7L, issued, foreign, headers -> headers.set("X-Gitlab-Token", issued.token())),
                HttpStatus.BAD_REQUEST,
                "invalid-event-route");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void shouldPublishOneEventThatTwoHooksOfTheConnectionDeliverUnderOneDedupKey() {
        GitLabWebhookSecretToken.Issued issued = webhookSecretToken.issue(ROUTE);
        Consumer<HttpHeaders> sameEvent = headers -> {
            headers.set("X-Gitlab-Token", issued.token());
            headers.set("X-Gitlab-Event", "Issue Hook");
            headers.set("X-Gitlab-Event-UUID", "event-1");
        };

        postToConnection(7L, issued, ROUTED_BODY, sameEvent.andThen(headers -> headers.set("Idempotency-Key", "a")));
        postToConnection(7L, issued, ROUTED_BODY, sameEvent.andThen(headers -> headers.set("Idempotency-Key", "b")));

        ArgumentCaptor<String> published = ArgumentCaptor.forClass(String.class);
        verify(publisher, times(2)).receive(any(), any(), published.capture(), any(), any());
        String dedupId = published.getAllValues().getFirst();
        assertThat(dedupId).startsWith("gitlab-c7-");
        assertThat(published.getAllValues()).containsOnly(dedupId);
    }

    @Test
    void shouldRejectAConnectionCredentialAnywhereElse() {
        GitLabWebhookSecretToken.Issued issued = webhookSecretToken.issue(ROUTE);
        String token = issued.token();
        GitLabWebhookSecretToken.Issued otherRoute =
                webhookSecretToken.issue(route("course.fixture.invalid/workshop-renamed", null));

        assertProblem(
                postToConnectionResponse(8L, issued, ROUTED_BODY, headers -> headers.set("X-Gitlab-Token", token)),
                HttpStatus.UNAUTHORIZED,
                "invalid");
        assertThat(postToConnection(7L, otherRoute, ROUTED_BODY, headers -> headers.set("X-Gitlab-Token", token)))
                .as("the URL of another route of the same connection")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(postToConnection(
                        7L,
                        new GitLabWebhookSecretToken.Issued(token, "unknown-key", issued.routeId()),
                        ROUTED_BODY,
                        headers -> headers.set("X-Gitlab-Token", token)))
                .as("a key the receiver does not hold")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertProblem(
                postToConnectionResponse(7L, issued, ROUTED_BODY, headers -> {
                    headers.set("X-Gitlab-Token", token);
                    headers.set("X-Gitlab-Instance", "https://gitlab.example.com");
                }),
                HttpStatus.UNAUTHORIZED,
                "invalid");
        assertProblem(
                postToConnectionResponse(7L, issued, ROUTED_BODY, headers -> {
                    headers.set("X-Gitlab-Token", token);
                    headers.set("X-Gitlab-Instance", ORIGIN + "/other");
                }),
                HttpStatus.UNAUTHORIZED,
                "invalid");
        assertThat(postToConnection(7L, issued, ROUTED_BODY, headers -> headers.set("X-Gitlab-Token", secret)))
                .as("the instance webhook secret on a connection endpoint")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void shouldReturnProblemDetailsWhenAuthenticatedPayloadIsInvalidJson() {
        byte[] body = "invalid-json-private-payload".getBytes(StandardCharsets.UTF_8);
        GitLabWebhookSecretToken.Issued issued = webhookSecretToken.issue(ROUTE);
        assertProblem(
                postToConnectionResponse(7L, issued, body, headers -> headers.set("X-Gitlab-Token", issued.token())),
                HttpStatus.BAD_REQUEST,
                "invalid-json");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void shouldReturnRetryableProblemDetailsWhenTheInboxCannotStore() {
        doThrow(new CannotGetJdbcConnectionException("database down"))
                .when(publisher)
                .receive(any(), any(), any(), any(), any());
        GitLabWebhookSecretToken.Issued issued = webhookSecretToken.issue(ROUTE);
        try {
            assertProblem(
                    postToConnectionResponse(
                            7L, issued, ROUTED_BODY, headers -> headers.set("X-Gitlab-Token", issued.token())),
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "store-failed");
            verify(publisher).receive(any(), any(), any(), any(), any());
        } finally {
            reset(publisher);
        }
    }

    private HttpStatusCode postToConnection(
            long connectionId, GitLabWebhookSecretToken.Issued route, byte[] body, Consumer<HttpHeaders> headers) {
        return postToConnectionResponse(connectionId, route, body, headers)
                .returnResult(Void.class)
                .getStatus();
    }

    private WebTestClient.ResponseSpec postToConnectionResponse(
            long connectionId, GitLabWebhookSecretToken.Issued route, byte[] body, Consumer<HttpHeaders> headers) {
        return webTestClient
                .post()
                .uri(ApiWebTestClient.root(
                        context,
                        GitLabConnectionWebhookController.PATH_PREFIX + connectionId + "/" + route.keyId() + "/"
                                + route.routeId()))
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers)
                .bodyValue(body)
                .exchange();
    }

    private HttpStatusCode post(byte[] body, Consumer<HttpHeaders> headers) {
        return postResponse(body, headers).returnResult(Void.class).getStatus();
    }

    private WebTestClient.ResponseSpec postResponse(byte[] body, Consumer<HttpHeaders> headers) {
        return webTestClient
                .post()
                .uri(ApiWebTestClient.root(context, "/webhooks/gitlab"))
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers)
                .bodyValue(body)
                .exchange();
    }

    private static void assertProblem(WebTestClient.ResponseSpec response, HttpStatus status, String detail) {
        response.expectStatus()
                .isEqualTo(status)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(status.value())
                .jsonPath("$.detail")
                .isEqualTo(detail)
                .jsonPath("$.error")
                .doesNotExist()
                .jsonPath("$.cause")
                .doesNotExist();
    }
}
