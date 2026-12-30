package de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class ConfiguredGitLabInstanceTest {

    @Test
    void shouldRefuseGitLabWhileItIsOff() {
        var instance = instance("https://gitlab.example.com", false);

        assertThatThrownBy(() -> instance.require(null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void shouldRefuseWorkspaceCreationWithoutAConfiguredOrigin() {
        for (String invalid : List.of("", " ", "https://gitlab.example.com/other")) {
            var instance = instance(invalid, true);

            assertThatThrownBy(() -> instance.require(null))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        }
    }

    @Test
    void shouldResolveTheConfiguredInstanceWhenGitLabIsAvailable() {
        var instance = instance("https://gitlab.example.com", true);

        assertThat(instance.require(null)).isEqualTo("https://gitlab.example.com");
    }

    @Test
    void shouldAcceptEquivalentOriginsButRefuseAnotherPathOrPort() {
        String url = "https://gitlab.example.com:8443";
        var instance = instance(url, true);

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

    @Test
    void shouldShowTheOriginAndKeepTheConfiguredAddress() {
        var instance = instance("https://GitLab.example.org/", true);

        assertThat(instance.setupUrl()).contains("https://gitlab.example.org");
        assertThat(instance.require(null)).isEqualTo("https://GitLab.example.org/");
        assertThat(instance("https://GitLab.example.org/", false).setupUrl()).isEmpty();
    }

    private static ConfiguredGitLabInstance instance(String url, boolean turnedOn) {
        return new ConfiguredGitLabInstance(new GitLabInstanceProperties(url), turnedOn);
    }
}
