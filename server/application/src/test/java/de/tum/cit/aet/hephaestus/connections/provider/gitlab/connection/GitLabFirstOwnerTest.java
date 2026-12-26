package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitLabFirstOwnerTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.com";

    private final List<String> asked = new ArrayList<>();

    @Test
    void shouldNameTheUserOfTheTokenWithTheAddressOfAPictureThatGitLabStores() {
        var rules = answering(
                HttpStatus.OK,
                "{\"id\":7,\"username\":\"ab12cde\",\"name\":\"Student\",\"avatar_url\":\"/uploads/a.png\","
                        + "\"web_url\":\"https://gitlab.example.com/ab12cde\",\"bot\":true}");

        assertThat(rules.findOwner(SERVER + "/", "token", "course"))
                .isEqualTo(new BootstrapOwner(
                        7L,
                        "ab12cde",
                        "Student",
                        SERVER + "/uploads/a.png",
                        "https://gitlab.example.com/ab12cde",
                        true));
        assertThat(asked).containsExactly(SERVER + "/api/v4/user Bearer token");
    }

    @ParameterizedTest
    @CsvSource({"OK, {}", "UNAUTHORIZED, {}", "FORBIDDEN, {}", "NOT_FOUND, {}"})
    void shouldAskForATokenWithAUserWhenGitLabNamesNone(HttpStatus status, String body) {
        var rules = answering(status, body);

        assertThatThrownBy(() -> rules.findOwner(SERVER, "token", "course"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("group 'course' at " + SERVER + " has no user identity");
    }

    /** The token can be good, so the start of the server must not say otherwise. */
    @ParameterizedTest
    @CsvSource({"BAD_GATEWAY, 3", "TOO_MANY_REQUESTS, 1"})
    void shouldNotBlameTheTokenWhenGitLabDoesNotAnswer(HttpStatus status, int requests) {
        var rules = answering(status, "{}");

        assertThatThrownBy(() -> rules.findOwner(SERVER, "token", "course"))
                .isInstanceOf(
                        status == HttpStatus.BAD_GATEWAY
                                ? WebClientResponseException.BadGateway.class
                                : ProviderReply.ThrottleException.class);
        assertThat(asked).hasSize(requests);
    }

    private GitLabFirstSourceRules answering(HttpStatus status, String body) {
        var gitlab = GitLabCallsFixture.answeredBy(mock(StoredCredentials.class), request -> {
            asked.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .build());
        });
        return new GitLabFirstSourceRules(
                mock(ConfiguredGitLabInstance.class), mock(CurrentAccountUsers.class), gitlab);
    }
}
