package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * The receiver derives a route's signing secret from the routing key alone: what the server issued verifies, a route
 * of a retired key or a malformed route id does not, and a rotated key keeps the previous key's routes verifiable.
 */
class OutlineWebhookSigningSecretTest extends BaseUnitTest {

    private static final String KEY = "outline-route-test-current-routing-secret-01";
    private static final String OTHER_KEY = "outline-route-test-other-routing-secret-0123";

    private static OutlineWebhookSigningSecret credential(String secret, @Nullable String previous) {
        return new OutlineWebhookSigningSecret(new WebhookRoutingProperties(secret, previous));
    }

    @Test
    void shouldDeriveTheIssuedSecretFromTheRouteWhenTheReceiverHasTheSameKey() {
        OutlineWebhookSigningSecret.Issued issued = credential(KEY, null).issue();

        assertThat(credential(KEY, null).signingSecret(issued.keyId(), issued.routeId()))
                .hasValueSatisfying(secret ->
                        assertThat(new String(secret, StandardCharsets.UTF_8)).isEqualTo(issued.signingSecret()));
    }

    /** Outline keeps the URL and the secret of each subscription. Another value would refuse its deliveries. */
    @Test
    void shouldDeriveTheSameSecretForARegisteredRoute() {
        OutlineWebhookSigningSecret signing = credential(KEY, null);

        assertThat(signing.issue().keyId()).isEqualTo("7NNv8wN_AjEMnbZU");
        assertThat(signing.signingSecret("7NNv8wN_AjEMnbZU", "AAECAwQFBgcICQoLDA0ODw"))
                .hasValueSatisfying(secret -> assertThat(new String(secret, StandardCharsets.UTF_8))
                        .isEqualTo("uxe3fhPcTHhlJHQZtYhkS-RYvOLFanXxd8TrEJrDkFI"));
    }

    @Test
    void shouldIssueANewSecretForEveryRouteWhenRegisteringTwice() {
        OutlineWebhookSigningSecret outlineWebhookSigningSecret = credential(KEY, null);

        OutlineWebhookSigningSecret.Issued first = outlineWebhookSigningSecret.issue();
        OutlineWebhookSigningSecret.Issued second = outlineWebhookSigningSecret.issue();

        assertThat(second.routeId()).isNotEqualTo(first.routeId());
        assertThat(second.signingSecret()).isNotEqualTo(first.signingSecret());
    }

    @Test
    void shouldDeriveTheSecretFromTheRoutingSecretWhenTheUrlIsKnown() {
        // Everything the URL carries, under another routing secret, yields another secret: the URL alone forges
        // nothing.
        OutlineWebhookSigningSecret.Issued issued = credential(KEY, null).issue();
        OutlineWebhookSigningSecret other = credential(OTHER_KEY, null);
        String otherKeyId = other.issue().keyId();

        assertThat(other.signingSecret(otherKeyId, issued.routeId()))
                .hasValueSatisfying(secret ->
                        assertThat(new String(secret, StandardCharsets.UTF_8)).isNotEqualTo(issued.signingSecret()));
    }

    @Test
    void shouldRejectARouteWhenItsKeyIsNotAccepted() {
        OutlineWebhookSigningSecret.Issued issued = credential(OTHER_KEY, null).issue();

        assertThat(credential(KEY, null).signingSecret(issued.keyId(), issued.routeId()))
                .isEmpty();
    }

    @Test
    void shouldKeepThePreviousKeysRoutesVerifiableWhenTheKeyRotates() {
        OutlineWebhookSigningSecret.Issued old = credential(OTHER_KEY, null).issue();
        OutlineWebhookSigningSecret rotated = credential(KEY, OTHER_KEY);

        assertThat(rotated.signingSecret(old.keyId(), old.routeId())).isPresent();
        assertThat(rotated.isCurrent(old.route())).isFalse();
        assertThat(rotated.isCurrent(rotated.issue().route())).isTrue();
    }

    @Test
    void shouldRejectARouteIdWhenItIsMalformed() {
        OutlineWebhookSigningSecret outlineWebhookSigningSecret = credential(KEY, null);
        String keyId = outlineWebhookSigningSecret.issue().keyId();

        assertThat(outlineWebhookSigningSecret.signingSecret(keyId, "short")).isEmpty();
        assertThat(outlineWebhookSigningSecret.signingSecret(keyId, "a".repeat(21) + "/"))
                .isEmpty();
    }
}
