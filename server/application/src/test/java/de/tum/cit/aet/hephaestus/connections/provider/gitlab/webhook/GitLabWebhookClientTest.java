package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.HookParent;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabWebhookClientTest extends BaseUnitTest {

    private static final Long SCOPE_ID = 1L;
    private static final long GROUP_ID = 42L;
    private static final String SERVER_URL = "https://gitlab.com";
    private static final String TOKEN = "glpat-test-token";
    private static final WebhookConfig CONFIG = new WebhookConfig(
            "https://example.com/webhooks/gitlab",
            "secret123",
            true, // mergeRequestsEvents
            true, // issuesEvents
            true, // confidentialIssuesEvents
            true, // noteEvents
            false, // confidentialNoteEvents
            true, // pushEvents
            true, // tagPushEvents
            false, // pipelineEvents
            true, // milestoneEvents
            true, // memberEvents
            true, // subgroupEvents
            true, // projectEvents
            true // enableSslVerification
            );

    @Mock
    private SourceCredentials credentials;

    private final List<String> asked = new ArrayList<>();
    private final Map<String, String> bodies = new HashMap<>();
    private HttpStatus status = HttpStatus.OK;
    private GitLabWebhookClient webhookClient;

    @BeforeEach
    void setUp() {
        webhookClient = new GitLabWebhookClient(GitLabCallsFixture.answeredBy(
                credentials,
                request -> Mono.fromSupplier(() -> {
                    assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION))
                            .isEqualTo("Bearer " + TOKEN);
                    asked.add(request.method() + " " + request.url());
                    var answer = ClientResponse.create(status);
                    String body = bodies.get(request.url().getPath());
                    if (body != null)
                        answer.header(HttpHeaders.CONTENT_TYPE, "application/json")
                                .body(body);
                    return answer.build();
                })));
    }

    private void stubCredential() {
        when(credentials.withToken(SCOPE_ID))
                .thenReturn(Optional.of(access(IntegrationKind.GITLAB, SERVER_URL + "/", TOKEN)));
    }

    private static SourceAccess access(IntegrationKind kind, String serverUrl, String token) {
        return new SourceAccess(token(kind, 1L, serverUrl), new BearerToken(token, null));
    }

    @Test
    void refusesRequestsWithoutAnActiveGitLabCredentialAndServer() {
        when(credentials.withToken(SCOPE_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(access(IntegrationKind.GITHUB, SERVER_URL, TOKEN)))
                .thenReturn(Optional.of(access(IntegrationKind.GITLAB, SERVER_URL, " ")));
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> webhookClient.listGroupWebhooks(SCOPE_ID, GROUP_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining(TOKEN);
        }
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldReportARegistrationWithoutACredentialAsNotSent() {
        when(credentials.withToken(SCOPE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> webhookClient.registerGroupWebhook(SCOPE_ID, GROUP_ID, CONFIG))
                .isInstanceOf(GitLabWebhookClient.NotSentException.class);
        assertThatThrownBy(() -> webhookClient.registerProjectWebhook(SCOPE_ID, 8L, CONFIG))
                .isInstanceOf(GitLabWebhookClient.NotSentException.class);
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldReportARegistrationWhoseConnectionEndsBeforeTheRequestAsNotSent() {
        when(credentials.withToken(SCOPE_ID))
                .thenReturn(Optional.of(access(IntegrationKind.GITLAB, SERVER_URL, TOKEN)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> webhookClient.registerGroupWebhook(SCOPE_ID, GROUP_ID, CONFIG))
                .isInstanceOf(GitLabWebhookClient.NotSentException.class)
                .hasCauseInstanceOf(ConnectionEndedException.class);
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldClassifyTheLatestHookEventWithoutExposingTheRequestOrResponse() {
        stubCredential();
        bodies.put("/api/v4/groups/42/hooks/11/events", """
                [{"response_status":"internal error","request_data":{"body":"private"}}]
                """);
        bodies.put("/api/v4/projects/8/hooks/12/events", """
                [{"response_status":"503","response_body":"certificate verify failed"}]
                """);
        bodies.put("/api/v4/projects/8/hooks/13/events", "[{\"response_status\":\"200\"}]");
        bodies.put("/api/v4/projects/8/hooks/14/events", "[{\"response_status\":202}]");
        bodies.put("/api/v4/projects/8/hooks/15/events", "[]");
        bodies.put("/api/v4/projects/8/hooks/16/events", "[{}]");

        assertThat(webhookClient.latestDelivery(1L, HookParent.GROUP, 42L, 11L)).isEqualTo(Delivery.CONNECTION_ERROR);
        assertThat(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 12L))
                .isEqualTo(Delivery.HTTP_ERROR);
        assertThat(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 13L))
                .isEqualTo(Delivery.SUCCESS);
        assertThat(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 14L))
                .isEqualTo(Delivery.SUCCESS);
        assertThat(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 15L))
                .isEqualTo(Delivery.NO_EVENTS);
        assertThat(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 16L))
                .isEqualTo(Delivery.UNKNOWN);
        assertThat(asked).hasSize(6).allMatch(request -> request.endsWith("/events?per_page=1"));
    }

    @Nested
    class RegisterWebhook {

        @Test
        void shouldRegisterWebhook() {
            stubCredential();
            bodies.put("/api/v4/groups/42/hooks", "{\"id\":99,\"url\":\"https://example.com/webhooks/gitlab\"}");

            assertThat(webhookClient.registerGroupWebhook(SCOPE_ID, GROUP_ID, CONFIG))
                    .isEqualTo(new WebhookInfo(99L, "https://example.com/webhooks/gitlab"));

            assertThat(asked).containsExactly("POST https://gitlab.com/api/v4/groups/42/hooks");
        }

        @Test
        void shouldSendARegistrationOnceAlsoAfterAnOutage() {
            stubCredential();
            status = HttpStatus.BAD_GATEWAY;

            assertThatThrownBy(() -> webhookClient.registerProjectWebhook(SCOPE_ID, 8L, CONFIG))
                    .isInstanceOf(WebClientResponseException.BadGateway.class);

            assertThat(asked).containsExactly("POST https://gitlab.com/api/v4/projects/8/hooks");
        }
    }

    @Nested
    class GetGroupWebhook {

        @Test
        void shouldReturnWebhookWhenFound() {
            stubCredential();
            bodies.put(
                    "/api/v4/groups/42/hooks/99",
                    "{\"id\":99,\"url\":\"https://example.com/webhooks/gitlab\",\"alert_status\":\"disabled\"}");

            assertThat(webhookClient.getGroupWebhook(SCOPE_ID, GROUP_ID, 99L))
                    .contains(new WebhookInfo(99L, "https://example.com/webhooks/gitlab", "disabled"));
        }

        @Test
        void shouldReturnEmptyWhen404() {
            stubCredential();
            status = HttpStatus.NOT_FOUND;

            assertThat(webhookClient.getGroupWebhook(SCOPE_ID, GROUP_ID, 999L)).isEmpty();
        }
    }

    @Nested
    class ListGroupWebhooks {

        @Test
        void shouldReturnListOfWebhooks() {
            stubCredential();
            bodies.put(
                    "/api/v4/groups/42/hooks",
                    "[{\"id\":1,\"url\":\"https://a.com/hooks\"},{\"id\":2,\"url\":\"https://b.com/hooks\"}]");

            assertThat(webhookClient.listGroupWebhooks(SCOPE_ID, GROUP_ID))
                    .containsExactly(
                            new WebhookInfo(1L, "https://a.com/hooks"), new WebhookInfo(2L, "https://b.com/hooks"));
        }

        @Test
        void shouldReturnEmptyList() {
            stubCredential();
            bodies.put("/api/v4/groups/42/hooks", "[]");

            assertThat(webhookClient.listGroupWebhooks(SCOPE_ID, GROUP_ID)).isEmpty();
        }
    }

    @Nested
    class DeregisterGroupWebhook {

        @ParameterizedTest
        @CsvSource({"NO_CONTENT, true", "ACCEPTED, false"})
        void shouldConfirmOnlyACompletedRemoval(HttpStatus answer, boolean confirmed) {
            status = answer;

            assertThat(webhookClient.deregisterGroupWebhookWithCredentials(
                            SERVER_URL, TOKEN, GROUP_ID, 99L, operation -> {}))
                    .isEqualTo(confirmed);
            assertThat(asked).containsExactly("DELETE https://gitlab.com/api/v4/groups/42/hooks/99");
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"NOT_FOUND", "INTERNAL_SERVER_ERROR"})
        void shouldNotConfirmARefusedRemoval(HttpStatus answer) {
            status = answer;

            assertThatThrownBy(() -> webhookClient.deregisterGroupWebhookWithCredentials(
                            SERVER_URL, TOKEN, GROUP_ID, 999L, operation -> {}))
                    .isInstanceOf(WebClientResponseException.class);
        }
    }

    @Nested
    class IsPermissionOrNotFoundError {

        @Test
        void shouldReturnTrueFor401() {
            assertThat(GitLabWebhookClient.isPermissionOrNotFoundError(HttpStatus.UNAUTHORIZED))
                    .isTrue();
        }

        @Test
        void shouldReturnTrueFor403() {
            assertThat(GitLabWebhookClient.isPermissionOrNotFoundError(HttpStatus.FORBIDDEN))
                    .isTrue();
        }

        @Test
        void shouldReturnTrueFor404() {
            assertThat(GitLabWebhookClient.isPermissionOrNotFoundError(HttpStatus.NOT_FOUND))
                    .isTrue();
        }

        @Test
        void shouldReturnFalseFor500() {
            assertThat(GitLabWebhookClient.isPermissionOrNotFoundError(HttpStatus.INTERNAL_SERVER_ERROR))
                    .isFalse();
        }
    }
}
