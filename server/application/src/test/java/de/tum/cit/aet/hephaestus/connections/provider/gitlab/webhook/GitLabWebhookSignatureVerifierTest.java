package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken.Issued;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class GitLabWebhookSignatureVerifierTest extends BaseUnitTest {
    private static final long CONNECTION = 5L;
    private static final JsonNode PUSH =
            new ObjectMapper().readTree("{\"object_kind\":\"push\",\"project\":{\"id\":7002}}");
    private static final GitLabWebhookRoute ROUTE = route(null);

    private final GitLabWebhookSecretToken gitLabWebhookSecretToken =
            new GitLabWebhookSecretToken(WebhookPropertiesFixture.withRouting(
                    new WebhookProperties.Routing("routing-key-for-webhook-verifier-tests", null)));
    private final Issued issued = gitLabWebhookSecretToken.issue(ROUTE);
    private final GitLabWebhookSignatureVerifier verifier =
            new GitLabWebhookSignatureVerifier(gitLabWebhookSecretToken, new GitLabSubjectKeyDeriver());

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "https://gitlab.example.com/")
    void shouldStoreADeliveryUnderItsConnectionWithTheHeadersOfItsRoute(@Nullable String instance) {
        var verified = verified(verify(address(CONNECTION, issued), issued.token(), instance));

        var event = verified.event().apply(PUSH);
        assertThat(event.subject()).isEqualTo("gitlab.?connection.5.push");
        assertThat(event.sender()).isEqualTo(ROUTE.sender());
        assertThat(event.endsAccess()).isFalse();
        assertThat(verified.deliveryKey().get()).isNotBlank();
        assertThat(event.headers()).isEqualTo(ROUTE.headers());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://other.example.com", "not a url"})
    void shouldRefuseADeliveryThatNamesAnotherServer(String instance) {
        assertThat(verify(address(CONNECTION, issued), issued.token(), instance))
                .isInstanceOf(VerificationResult.Invalid.class);
    }

    @Test
    void shouldRefuseADeliveryWithoutATokenOrWithTheTokenOfAnotherRoute() {
        var other = gitLabWebhookSecretToken.issue(route(7002L));

        assertThat(verify(address(CONNECTION, issued), null, null))
                .isInstanceOf(VerificationResult.MissingSignature.class);
        assertThat(verify(address(CONNECTION + 1, issued), issued.token(), null))
                .isInstanceOf(VerificationResult.Invalid.class);
        assertThat(verify(address(CONNECTION, other), issued.token(), null))
                .isInstanceOf(VerificationResult.Invalid.class);
    }

    /** GitLab has no address without a connection. Each of these carries a token that is valid at its own address. */
    @Test
    void shouldRefuseAValidTokenAtEachOtherAddress() {
        String own = address(CONNECTION, issued);
        assertThat(verify(own, issued.token(), null)).isInstanceOf(VerificationResult.Verified.class);

        for (String path : new String[] {
            "",
            "/",
            "/connections",
            own + "/",
            own + "/more",
            own.replace("/connections/", "/connection/"),
            own.replace("/connections/5/", "/connections/05/"),
            own.replace("/connections/5/", "/connections/99999999999999999999/"),
            own.replace("/connections/5/", "/connections/five/"),
            "/connections" + own
        }) {
            assertThat(verify(path, issued.token(), null)).as(path).isInstanceOf(VerificationResult.Invalid.class);
        }
    }

    @Test
    void shouldLetAProjectHookSendOnlyItsOwnProject() {
        var own = gitLabWebhookSecretToken.issue(route(7002L));
        var foreign = gitLabWebhookSecretToken.issue(route(7001L));

        assertThat(verified(verify(address(CONNECTION, own), own.token(), null))
                        .event()
                        .apply(PUSH)
                        .subject())
                .isEqualTo("gitlab.?connection.5.push");
        var event = verified(verify(address(CONNECTION, foreign), foreign.token(), null))
                .event();
        assertThatIllegalArgumentException().isThrownBy(() -> event.apply(PUSH));
    }

    private static GitLabWebhookRoute route(@Nullable Long projectId) {
        return new GitLabWebhookRoute(
                CONNECTION,
                1L,
                "https://gitlab.example.com",
                42L,
                "my-org",
                UUID.fromString("6d4f0c1e-0000-4000-8000-000000000001"),
                UUID.fromString("6d4f0c1e-0000-4000-8000-000000000002"),
                projectId);
    }

    private static String address(long connectionId, Issued issued) {
        return "/connections/" + connectionId + "/" + issued.keyId() + "/" + issued.routeId();
    }

    private static VerificationResult.Verified verified(VerificationResult result) {
        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
        return (VerificationResult.Verified) result;
    }

    private VerificationResult verify(String path, @Nullable String token, @Nullable String instance) {
        var headers = new HashMap<String, String>();
        if (token != null) headers.put("X-Gitlab-Token", token);
        if (instance != null) headers.put("X-Gitlab-Instance", instance);
        return verifier.verify(
                new WebhookRequest(path, null, PUSH.toString().getBytes(StandardCharsets.UTF_8), headers));
    }
}
