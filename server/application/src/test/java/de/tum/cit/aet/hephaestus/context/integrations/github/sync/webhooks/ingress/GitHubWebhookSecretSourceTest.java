package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** How the server reads the GitHub webhook secrets, and when it refuses to start with them. */
class GitHubWebhookSecretSourceTest extends BaseUnitTest {

    private static final String CURRENT = "current-webhook-secret-of-32-characters";
    private static final String PREVIOUS = "previous-webhook-secret-of-32-characters";
    private static final String UNTIL = "2027-01-10T12:00:00Z";
    private static final String ROUTING = "routing-secret-of-at-least-32-characters";
    private static final String PREVIOUS_ROUTING = "previous-routing-secret-of-32-characters";

    @Test
    @DisplayName("both secrets bind, and the text form shows neither")
    void shouldBindBothSecretsWhenThePreviousOneIsSet() {
        start(CURRENT, PREVIOUS, ROUTING, PREVIOUS_ROUTING, context -> {
            assertThat(context).hasNotFailed();
            var properties = context.getBean(GitHubWebhookProperties.class);
            assertThat(properties.webhookSecret()).isEqualTo(CURRENT);
            assertThat(properties.webhookSecretPrevious()).isEqualTo(PREVIOUS);
            assertThat(properties.webhookSecretPreviousUntil()).isEqualTo(UNTIL);
            assertThat(properties.toString())
                    .contains("webhookSecret=<redacted>", "webhookSecretPrevious=<redacted>")
                    .doesNotContain(CURRENT, PREVIOUS);
        });
    }

    @Test
    void shouldReadNoPreviousSecretWhenItIsBlank() {
        start(
                CURRENT,
                "",
                ROUTING,
                "",
                context -> assertThat(
                                context.getBean(GitHubWebhookProperties.class).webhookSecretPrevious())
                        .isNull());
    }

    @Test
    void shouldStartWithoutAnySecret() {
        start("", "", "", "", context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(GitHubWebhookProperties.class).toString())
                    .contains("webhookSecret=<unset>", "webhookSecretPrevious=<unset>");
        });
    }

    @Test
    void shouldRefuseToStartWhenThePreviousSecretCannotBelongToARotation() {
        start("", PREVIOUS, ROUTING, "", refused("webhook-secret-previous requires webhook-secret"));
        start(CURRENT, CURRENT, ROUTING, "", refused("webhook-secret-previous must differ from webhook-secret"));
        start(CURRENT, "too-short", ROUTING, "", refused("webhook-secret-previous must be at least 32 characters"));
    }

    @Test
    @DisplayName("a secret that GitHub holds or held does not sign routes")
    void shouldRefuseToStartWhenARoutingSecretIsAWebhookSecret() {
        var refused = refused("hephaestus.connections.webhook.signing-key and its previous value must differ from"
                + " hephaestus.integration.github.webhook-secret and its previous value");
        start(CURRENT, "", CURRENT, "", refused);
        start(CURRENT, "", ROUTING, CURRENT, refused);
        start(CURRENT, PREVIOUS, PREVIOUS, "", refused);
        start(CURRENT, PREVIOUS, ROUTING, PREVIOUS, refused);
    }

    private static Consumer<AssertableApplicationContext> refused(String message) {
        return context -> assertThat(context)
                .getFailure()
                .rootCause()
                .hasMessage(message)
                .hasMessageNotContainingAny(CURRENT, PREVIOUS);
    }

    private static void start(
            String secret,
            String previous,
            String routing,
            String previousRouting,
            Consumer<AssertableApplicationContext> check) {
        new ApplicationContextRunner()
                .withUserConfiguration(Settings.class)
                .withPropertyValues(
                        "hephaestus.integration.github.webhook-secret=" + secret,
                        "hephaestus.integration.github.webhook-secret-previous=" + previous,
                        "hephaestus.integration.github.webhook-secret-previous-until=" + UNTIL,
                        "hephaestus.connections.webhook.signing-key=" + routing,
                        "hephaestus.connections.webhook.signing-key-previous=" + previousRouting)
                .run(check::accept);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({GitHubWebhookProperties.class, WebhookRoutingProperties.class})
    @Import(GitHubWebhookSecretSource.class)
    static class Settings {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2027-01-05T12:00:00Z"), ZoneOffset.UTC);
        }
    }
}
