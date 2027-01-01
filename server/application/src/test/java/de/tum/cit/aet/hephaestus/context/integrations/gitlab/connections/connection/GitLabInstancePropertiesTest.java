package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

@Tag("unit")
class GitLabInstancePropertiesTest {
    private static final String DEFAULT_SERVER_URL = "hephaestus.integration.gitlab.default-server-url=";
    private static final String FURTHER_SERVER_URLS = "hephaestus.integration.gitlab.further-server-urls=";

    @EnableConfigurationProperties(GitLabInstanceProperties.class)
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

    @Test
    void shouldStartWithFurtherServers() {
        context.withPropertyValues(FURTHER_SERVER_URLS + "https://gitlab.example.com,https://gitlab.example.org:8443/")
                .run(started -> assertThat(
                                started.getBean(GitLabInstanceProperties.class).furtherServerUrls())
                        .hasSize(2));
    }

    @Test
    void shouldStartWhenTheFurtherServersAreEmpty() {
        context.withPropertyValues(FURTHER_SERVER_URLS)
                .run(started -> assertThat(
                                started.getBean(GitLabInstanceProperties.class).furtherServerUrls())
                        .isEmpty());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://host.example/gitlab",
                "gitlab.example.com",
                "https://GitLab.com:443/",
                "https://gitlab.example.com,https://GITLAB.example.com/"
            })
    void shouldRefuseToStartWhenAFurtherServerIsNoOriginOrNamedTwice(String urls) {
        context.withPropertyValues(FURTHER_SERVER_URLS + urls)
                .run(started -> assertThat(started).getFailure().rootCause().hasMessageContaining("each server once"));
    }
}
