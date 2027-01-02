package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** How the server reads when it renews a GitLab token. */
class GitLabTokenRotationPropertiesTest extends BaseUnitTest {

    private final ApplicationContextRunner server =
            new ApplicationContextRunner().withUserConfiguration(Settings.class);

    @Test
    void shouldReadTheThresholdAndTheLifetime() {
        server.run(context -> assertThat(context.getBean(GitLabTokenRotationProperties.class))
                .isEqualTo(new GitLabTokenRotationProperties(7, 90)));
        server.withPropertyValues(
                        "hephaestus.integration.gitlab.access-token-rotation.threshold-days=0",
                        "hephaestus.integration.gitlab.access-token-rotation.validity-days=30")
                .run(context -> assertThat(context.getBean(GitLabTokenRotationProperties.class))
                        .isEqualTo(new GitLabTokenRotationProperties(0, 30)));
    }

    @Test
    void shouldRefuseToStartWithATokenThatCannotLive() {
        server.withPropertyValues("hephaestus.integration.gitlab.access-token-rotation.threshold-days=-1")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessage("threshold-days must be >= 0, got: -1"));
        server.withPropertyValues("hephaestus.integration.gitlab.access-token-rotation.validity-days=0")
                .run(context ->
                        assertThat(context).getFailure().rootCause().hasMessage("validity-days must be >= 1, got: 0"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GitLabTokenRotationProperties.class)
    static class Settings {}
}
