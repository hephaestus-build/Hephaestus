package de.tum.cit.aet.hephaestus.connections.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** How the server reads the signing keys of its webhooks. */
class WebhookPropertiesTest extends BaseUnitTest {

    private static final String CURRENT = "current-signing-key-of-at-least-32-characters";
    private static final String PREVIOUS = "previous-signing-key-of-at-least-32-characters";

    @Test
    void shouldBindBothKeysAndShowNeitherInItsText() {
        bind(CURRENT, PREVIOUS, context -> {
            WebhookProperties properties = context.getBean(WebhookProperties.class);
            assertThat(properties.signingKey()).isEqualTo(CURRENT);
            assertThat(properties.signingKeyPrevious()).isEqualTo(PREVIOUS);
            assertThat(properties.toString()).doesNotContain(CURRENT, PREVIOUS);
        });
    }

    @Test
    void shouldReadNoKeyWhenItIsBlank() {
        bind("", "", context -> {
            WebhookProperties properties = context.getBean(WebhookProperties.class);
            assertThat(properties.signingKey()).isNull();
            assertThat(properties.signingKeyPrevious()).isNull();
        });
    }

    @Test
    void shouldRefuseToStartWhenAKeyCannotSignOrCannotBelongToARotation() {
        bind("too-short", "", refused("signing-key must be at least 32 characters"));
        bind("", PREVIOUS, refused("signing-key-previous requires signing-key"));
        bind(CURRENT, CURRENT, refused("signing-key-previous must differ from signing-key"));
        bind(CURRENT, "too-short", refused("signing-key-previous must be at least 32 characters"));
    }

    private static Consumer<AssertableApplicationContext> refused(String message) {
        return context ->
                assertThat(context).getFailure().rootCause().hasMessage(message).hasMessageNotContaining(CURRENT);
    }

    private static void bind(String key, String previous, Consumer<AssertableApplicationContext> check) {
        new ApplicationContextRunner()
                .withUserConfiguration(Properties.class)
                .withPropertyValues(
                        "hephaestus.connections.webhook.signing-key=" + key,
                        "hephaestus.connections.webhook.signing-key-previous=" + previous)
                .run(check::accept);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(WebhookProperties.class)
    static class Properties {}
}
