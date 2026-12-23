package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class ConfiguredGitLabInstanceTest {

    @Test
    void shouldRefuseGitLabWhenNoGitLabProviderIsAvailable() {
        var instance = new ConfiguredGitLabInstance(List.of(provider(IntegrationKind.GITHUB, "https://github.com")));

        assertThatThrownBy(() -> instance.require(null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void shouldRefuseWorkspaceCreationWithoutAConfiguredOrigin() {
        for (String invalid : List.of("", " ", "https://gitlab.example.com/other")) {
            var instance = new ConfiguredGitLabInstance(List.of(provider(IntegrationKind.GITLAB, invalid)));

            assertThatThrownBy(() -> instance.require(null))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        }
    }

    @Test
    void shouldResolveTheConfiguredInstanceWhenGitLabIsAvailable() {
        var instance =
                new ConfiguredGitLabInstance(List.of(provider(IntegrationKind.GITLAB, "https://gitlab.example.com")));

        assertThat(instance.require(null)).isEqualTo("https://gitlab.example.com");
    }

    @Test
    void shouldAcceptEquivalentOriginsButRefuseAnotherPathOrPort() {
        String url = "https://gitlab.example.com:8443";
        var instance = new ConfiguredGitLabInstance(List.of(provider(IntegrationKind.GITLAB, url)));

        assertThat(instance.require("HTTPS://GitLab.example.com:8443/")).isEqualTo(url);
        for (String invalid : List.of(
                url + "/other",
                url + "/%2F",
                url + "//",
                url + "?next=/other",
                url + "#other",
                "https://gitlab.example.com")) {
            assertThatThrownBy(() -> instance.require(invalid))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        }
    }

    private static WorkspaceProviderAvailability provider(IntegrationKind kind, String url) {
        return new WorkspaceProviderAvailability() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public Optional<String> hintUrl() {
                return Optional.of(url);
            }
        };
    }
}
