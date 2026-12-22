package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

@Tag("unit")
class GitLabPropertiesTest {
    private static final String DEFAULT_SERVER_URL = "hephaestus.integration.gitlab.default-server-url=";

    @EnableConfigurationProperties(GitLabProperties.class)
    static class TestConfiguration {}

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class, ValidationAutoConfiguration.class);

    @Test
    void shouldStartWithTheDefaultInstance() {
        context.run(started -> assertThat(started).hasNotFailed());
    }

    @Test
    void shouldStartWhenOnlyKeyedLoginProvidersHaveAnAddress() {
        context.withPropertyValues(DEFAULT_SERVER_URL)
                .run(started -> assertThat(started).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"https://gitlab.example.com", "https://gitlab.example.com/", "https://gitlab.example.com:8443"})
    void shouldStartWhenTheServerUrlIsAnOrigin(String url) {
        context.withPropertyValues(DEFAULT_SERVER_URL + url)
                .run(started -> assertThat(started).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://host.example/gitlab", "https://host.example/gitlab/", "https://host.example/a b"})
    void shouldRefuseToStartWhenTheServerUrlHasAPath(String url) {
        context.withPropertyValues(DEFAULT_SERVER_URL + url)
                .run(started -> assertThat(started).getFailure().rootCause().hasMessageContaining("without a path"));
    }
}
