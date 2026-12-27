package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitHubFirstOwnerTest extends BaseUnitTest {
    private static final String SERVER = "https://github.com";

    private final List<String> asked = new ArrayList<>();

    @Test
    void shouldNameTheAccountAsGitHubShowsItToTheTokenOfTheSettings() {
        var rules = answering(
                HttpStatus.OK,
                "{\"id\":7,\"login\":\"Octo\",\"name\":\"Octo Cat\",\"avatar_url\":\"https://img.example/7\","
                        + "\"html_url\":\"https://github.com/Octo\"}");

        assertThat(rules.findOwner(SERVER, "token", "octo"))
                .isEqualTo(new BootstrapOwner(
                        7L, "Octo", "Octo Cat", "https://img.example/7", "https://github.com/Octo", null));
        assertThat(asked).containsExactly("https://api.github.com/users/octo Bearer token");
    }

    @Test
    void shouldNameNoOwnerWithoutAnId() {
        assertThatThrownBy(() -> answering(HttpStatus.OK, "{}").findOwner(SERVER, "token", "octo"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'octo'");
    }

    /** GitHub answers a former path with the repository of today, and the caller compares the two. */
    @Test
    void shouldFindARepositoryUnderThePathThatGitHubReports() {
        var rules = answering(HttpStatus.OK, "{\"id\":9101,\"full_name\":\"Shared-Org/Renamed\"}");

        assertThat(rules.findRepository(SERVER, "token", "shared-org/former"))
                .contains(new SelectedRepository(9101L, "Shared-Org/Renamed"));
        assertThat(asked).containsExactly("https://api.github.com/repos/shared-org/former Bearer token");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "NOT_FOUND | {}",
                "FORBIDDEN | {}",
                "UNAUTHORIZED | {}",
                "OK | {\"id\":9101}",
                "OK | {\"full_name\":\"shared-org/repository\"}"
            })
    void shouldFindNoRepositoryThatGitHubDoesNotShowToTheToken(HttpStatus status, String body) {
        assertThat(answering(status, body).findRepository(SERVER, "token", "shared-org/repository"))
                .isEmpty();
        assertThat(asked).hasSize(1);
    }

    /** The name and the token can be good, so the start of the server must not blame them. */
    @Test
    void shouldNotBlameTheTokenWhenGitHubDoesNotAnswer() {
        var rules = answering(HttpStatus.BAD_GATEWAY, "{}");

        assertThatThrownBy(() -> rules.findRepository(SERVER, "token", "shared-org/repository"))
                .isInstanceOf(WebClientResponseException.BadGateway.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"repository", "/repository", "shared-org/", "shared-org/repository/issues"})
    void shouldNotAskForANameThatIsNoPathOfARepository(String name) {
        assertThat(answering(HttpStatus.OK, "{}").findRepository(SERVER, "token", name))
                .isEmpty();
        assertThat(asked).isEmpty();
    }

    private GitHubFirstSourceRules answering(HttpStatus status, String body) {
        ExchangeFilterFunction github = (request, _) -> {
            asked.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .build());
        };
        return new GitHubFirstSourceRules(
                mock(CurrentAccountUsers.class),
                GitHubCallsFixture.over(github, "stored"),
                mock(GitHubProperties.class));
    }
}
