package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken.Issued;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookIngestPipeline;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@Tag("unit")
class GitLabConnectionWebhookControllerTest extends BaseUnitTest {
    private static final long CONNECTION = 5L;
    private static final byte[] BODY = "{\"object_kind\":\"push\"}".getBytes(StandardCharsets.UTF_8);
    private static final GitLabWebhookRoute ROUTE = new GitLabWebhookRoute(
            CONNECTION,
            1L,
            "https://gitlab.example.com",
            42L,
            "my-org",
            UUID.fromString("6d4f0c1e-0000-4000-8000-000000000001"),
            UUID.fromString("6d4f0c1e-0000-4000-8000-000000000002"),
            null);

    private final GitLabWebhookSecretToken gitLabWebhookSecretToken =
            new GitLabWebhookSecretToken(WebhookPropertiesFixture.withRouting(
                    new WebhookProperties.Routing("routing-key-for-webhook-controller-tests", null)));
    private final Issued issued = gitLabWebhookSecretToken.issue(ROUTE);

    @Mock
    private WebhookIngestPipeline pipeline;

    private GitLabConnectionWebhookController controller;

    @BeforeEach
    void setUp() {
        controller = new GitLabConnectionWebhookController(
                pipeline, gitLabWebhookSecretToken, new GitLabSubjectKeyDeriver());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "https://gitlab.example.com/")
    void shouldPublishADeliveryWithTheHeadersOfItsRoute(@Nullable String instance) throws IOException {
        doReturn(ResponseEntity.accepted().build())
                .when(pipeline)
                .publishAuthenticated(any(), any(), anyMap(), any(), anyString(), anyMap());

        assertThat(deliver(CONNECTION, issued.token(), instance).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);

        verify(pipeline)
                .publishAuthenticated(
                        eq(IntegrationKind.GITLAB), eq(BODY), anyMap(), any(), anyString(), eq(ROUTE.headers()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://other.example.com", "not a url"})
    void shouldRefuseADeliveryThatNamesAnotherServer(String instance) throws IOException {
        assertThat(deliver(CONNECTION, issued.token(), instance).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        verifyNoInteractions(pipeline);
    }

    @Test
    void shouldRefuseADeliveryWithoutATokenOrWithTheTokenOfAnotherConnection() throws IOException {
        assertThat(deliver(CONNECTION, null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(deliver(CONNECTION + 1, issued.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        verifyNoInteractions(pipeline);
    }

    private ResponseEntity<?> deliver(long connectionId, @Nullable String token, @Nullable String instance)
            throws IOException {
        var request = new MockHttpServletRequest();
        request.setContent(BODY);
        if (token != null) request.addHeader("X-Gitlab-Token", token);
        if (instance != null) request.addHeader("X-Gitlab-Instance", instance);
        return controller.ingest(connectionId, issued.keyId(), issued.routeId(), request);
    }
}
