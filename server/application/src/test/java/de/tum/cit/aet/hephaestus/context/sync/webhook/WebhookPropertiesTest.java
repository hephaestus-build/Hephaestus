package de.tum.cit.aet.hephaestus.context.sync.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** How the receiver reads its own settings. */
class WebhookPropertiesTest extends BaseUnitTest {

    private final ApplicationContextRunner server =
            new ApplicationContextRunner().withUserConfiguration(Settings.class);

    @Test
    void shouldReadTheLargestPayload() {
        server.run(
                context -> assertThat(context.getBean(WebhookProperties.class).maxPayloadBytes())
                        .isEqualTo(26_214_400L));
        server.withPropertyValues("hephaestus.connections.webhook.max-payload-bytes=1024")
                .run(context -> assertThat(
                                context.getBean(WebhookProperties.class).maxPayloadBytes())
                        .isEqualTo(1024L));
    }

    @Test
    void shouldRefuseToStartWithoutRoomForAPayload() {
        server.withPropertyValues("hephaestus.connections.webhook.max-payload-bytes=0")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessage("max-payload-bytes must be >= 1, got: 0"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(WebhookProperties.class)
    static class Settings {}
}
