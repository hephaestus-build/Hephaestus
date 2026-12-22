package de.tum.cit.aet.hephaestus.connections.scm.github.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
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

/** How the server reads the previous GitHub webhook secret of a rotation. */
class GitHubWebhookPropertiesTest extends BaseUnitTest {

    private static final String CURRENT = "current-webhook-secret-of-32-characters";
    private static final String PREVIOUS = "previous-webhook-secret-of-32-characters";
    private static final String UNTIL = "2027-01-10T12:00:00Z";
    private static final String KEY = "signing-key-of-at-least-32-characters";

    @Test
    @DisplayName("both secrets bind, and the text form shows neither")
    void shouldBindBothSecretsWhenThePreviousOneIsSet() {
        bind(CURRENT, PREVIOUS, KEY, context -> {
            GitHubWebhookProperties properties = context.getBean(GitHubWebhookProperties.class);
            assertThat(properties.webhookSecretPrevious()).isEqualTo(PREVIOUS);
            assertThat(properties.webhookSecretPreviousUntil()).isEqualTo(UNTIL);
            assertThat(properties.toString()).doesNotContain(CURRENT, PREVIOUS);
        });
    }

    @Test
    void shouldReadNoPreviousSecretWhenItIsBlank() {
        bind(
                CURRENT,
                "",
                KEY,
                context -> assertThat(
                                context.getBean(GitHubWebhookProperties.class).webhookSecretPrevious())
                        .isNull());
    }

    @Test
    void shouldRefuseToStartWhenThePreviousSecretCannotBelongToARotation() {
        bind("", PREVIOUS, KEY, refused("webhook-secret-previous requires webhook-secret"));
        bind(CURRENT, CURRENT, KEY, refused("webhook-secret-previous must differ from webhook-secret"));
        bind(CURRENT, "too-short", KEY, refused("webhook-secret-previous must be at least 32 characters"));
    }

    @Test
    @DisplayName("a secret that GitHub has or had does not sign routes")
    void shouldRefuseToStartWhenTheSigningKeyIsASecretOfGitHub() {
        String message = "hephaestus.connections.webhook.signing-key and its previous value must differ from"
                + " hephaestus.integration.github.webhook-secret and its previous value";
        bind(CURRENT, PREVIOUS, CURRENT, refused(message));
        bind(CURRENT, PREVIOUS, PREVIOUS, refused(message));
    }

    private static Consumer<AssertableApplicationContext> refused(String message) {
        return context ->
                assertThat(context).getFailure().rootCause().hasMessage(message).hasMessageNotContaining(CURRENT);
    }

    private static void bind(String secret, String previous, String key, Consumer<AssertableApplicationContext> check) {
        new ApplicationContextRunner()
                .withUserConfiguration(Receiver.class)
                .withPropertyValues(
                        "hephaestus.integration.github.webhook-secret=" + secret,
                        "hephaestus.integration.github.webhook-secret-previous=" + previous,
                        "hephaestus.integration.github.webhook-secret-previous-until=" + UNTIL,
                        "hephaestus.connections.webhook.signing-key=" + key)
                .run(check::accept);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({GitHubWebhookProperties.class, WebhookProperties.class})
    @Import(GitHubWebhookSecretSource.class)
    static class Receiver {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2027-01-05T12:00:00Z"), ZoneOffset.UTC);
        }
    }
}
