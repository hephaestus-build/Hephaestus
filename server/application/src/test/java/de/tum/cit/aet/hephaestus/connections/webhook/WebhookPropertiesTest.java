package de.tum.cit.aet.hephaestus.connections.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** How the server reads the previous GitHub webhook secret of a rotation. */
class WebhookPropertiesTest extends BaseUnitTest {

    private static final String CURRENT = "current-webhook-secret-of-32-characters";
    private static final String PREVIOUS = "previous-webhook-secret-of-32-characters";
    private static final String UNTIL = "2027-01-10T12:00:00Z";
    private static final String ROUTING = "routing-secret-of-at-least-32-characters";

    @Test
    @DisplayName("both secrets bind, and the text form shows neither")
    void shouldBindBothSecretsWhenThePreviousOneIsSet() {
        bind(CURRENT, PREVIOUS, ROUTING, context -> {
            WebhookProperties properties = context.getBean(WebhookProperties.class);
            assertThat(properties.previousSecret()).isEqualTo(PREVIOUS);
            assertThat(properties.previousSecretUntil()).isEqualTo(UNTIL);
            assertThat(properties.toString()).doesNotContain(CURRENT, PREVIOUS, ROUTING);
        });
    }

    @Test
    void shouldReadNoPreviousSecretWhenItIsBlank() {
        bind(
                CURRENT,
                "",
                ROUTING,
                context -> assertThat(context.getBean(WebhookProperties.class).previousSecret())
                        .isNull());
    }

    @Test
    void shouldRefuseToStartWhenThePreviousSecretCannotBelongToARotation() {
        bind("", PREVIOUS, ROUTING, refused("previousSecret requires secret"));
        bind(CURRENT, CURRENT, ROUTING, refused("previousSecret must differ from secret"));
        bind(CURRENT, "too-short", ROUTING, refused("previousSecret must be at least 32 characters"));
    }

    @Test
    @DisplayName("a secret that GitHub held does not sign routes")
    void shouldRefuseToStartWhenTheRoutingSecretIsThePreviousWebhookSecret() {
        bind(CURRENT, PREVIOUS, PREVIOUS, context -> assertThat(context).hasFailed());
    }

    private static Consumer<AssertableApplicationContext> refused(String message) {
        return context ->
                assertThat(context).getFailure().rootCause().hasMessage(message).hasMessageNotContaining(CURRENT);
    }

    private static void bind(
            String secret, String previous, String routing, Consumer<AssertableApplicationContext> check) {
        new ApplicationContextRunner()
                .withUserConfiguration(Properties.class)
                .withPropertyValues(
                        "hephaestus.webhook.secret=" + secret,
                        "hephaestus.webhook.previous-secret=" + previous,
                        "hephaestus.webhook.previous-secret-until=" + UNTIL,
                        "hephaestus.webhook.routing.secret=" + routing)
                .run(check::accept);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(WebhookProperties.class)
    static class Properties {}
}
