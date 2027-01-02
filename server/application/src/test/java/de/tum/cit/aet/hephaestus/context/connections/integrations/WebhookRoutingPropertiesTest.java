package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** How the server reads the keys that sign the routes of its own webhooks. */
class WebhookRoutingPropertiesTest extends BaseUnitTest {

    private static final String CURRENT = "routing-secret-of-at-least-32-characters";
    private static final String PREVIOUS = "previous-routing-secret-of-32-characters";

    @Test
    void shouldBindBothKeysAndShowNeither() {
        bind(CURRENT, PREVIOUS, context -> {
            var routing = context.getBean(WebhookRoutingProperties.class);
            assertThat(routing.signingKey()).isEqualTo(CURRENT);
            assertThat(routing.signingKeyPrevious()).isEqualTo(PREVIOUS);
            assertThat(routing.toString()).doesNotContain(CURRENT, PREVIOUS);
        });
    }

    @Test
    void shouldReadNoKeyWhenItIsBlank() {
        bind(" ", "", context -> {
            var routing = context.getBean(WebhookRoutingProperties.class);
            assertThat(routing.signingKey()).isNull();
            assertThat(routing.signingKeyPrevious()).isNull();
        });
    }

    @Test
    void shouldRefuseToStartWithAKeyThatIsShortRepeatedOrWithoutACurrentOne() {
        bind("too-short", "", refused("signing-key must be at least 32 characters"));
        bind(CURRENT, "too-short", refused("signing-key-previous must be at least 32 characters"));
        bind(CURRENT, CURRENT, refused("signing-key-previous must differ from signing-key"));
        bind("", PREVIOUS, refused("signing-key-previous requires signing-key"));
    }

    private static Consumer<AssertableApplicationContext> refused(String message) {
        return context -> assertThat(context)
                .getFailure()
                .rootCause()
                .hasMessage(message)
                .hasMessageNotContainingAny(CURRENT, PREVIOUS);
    }

    private static void bind(String secret, String previous, Consumer<AssertableApplicationContext> check) {
        new ApplicationContextRunner()
                .withUserConfiguration(Settings.class)
                .withPropertyValues(
                        "hephaestus.connections.webhook.signing-key=" + secret,
                        "hephaestus.connections.webhook.signing-key-previous=" + previous)
                .run(check::accept);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(WebhookRoutingProperties.class)
    static class Settings {}
}
