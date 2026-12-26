package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubDefaultWorkspace;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabDefaultWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** The names of the settings that an operator writes. */
class DefaultWorkspaceSettingsTest extends BaseUnitTest {
    private final ApplicationContextRunner context =
            new ApplicationContextRunner().withUserConfiguration(TestConfiguration.class);

    @Test
    void shouldReadBothDefaultWorkspacesFromTheirSettings() {
        context.withPropertyValues(
                        "hephaestus.workspace.init-default=true",
                        "hephaestus.workspace.default.login=org",
                        "hephaestus.workspace.default.token=github-token",
                        "hephaestus.workspace.default.repositories-to-monitor=org/a,org/b",
                        "hephaestus.workspace.init-gitlab-default=true",
                        "hephaestus.workspace.gitlab-default.login=group/course",
                        "hephaestus.workspace.gitlab-default.token=gitlab-token",
                        "hephaestus.workspace.gitlab-default.server-url=https://gitlab.example.com")
                .run(result -> {
                    assertThat(result.getBean(GitHubDefaultWorkspace.Settings.class))
                            .isEqualTo(new GitHubDefaultWorkspace.Settings(
                                    true,
                                    new GitHubDefaultWorkspace.Account(
                                            "org", "github-token", List.of("org/a", "org/b"))));
                    assertThat(result.getBean(GitLabDefaultWorkspace.Settings.class))
                            .isEqualTo(new GitLabDefaultWorkspace.Settings(
                                    true,
                                    new GitLabDefaultWorkspace.Account(
                                            "group/course", "gitlab-token", "https://gitlab.example.com")));
                });
    }

    @Test
    void shouldStartNoDefaultWorkspaceWithoutSettings() {
        context.run(result -> {
            assertThat(result.getBean(GitHubDefaultWorkspace.Settings.class).initDefault())
                    .isFalse();
            assertThat(result.getBean(GitLabDefaultWorkspace.Settings.class).initGitlabDefault())
                    .isFalse();
        });
    }

    @Test
    void shouldRefuseADefaultWorkspaceWithoutAToken() {
        context.withPropertyValues("hephaestus.workspace.init-default=true", "hephaestus.workspace.default.login=org")
                .run(result -> assertThat(result.getStartupFailure())
                        .rootCause()
                        .hasMessageContaining("hephaestus.workspace.default.token must not be blank"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({GitHubDefaultWorkspace.Settings.class, GitLabDefaultWorkspace.Settings.class})
    static class TestConfiguration {}
}
