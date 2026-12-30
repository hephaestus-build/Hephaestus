package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitHubAppInstallationsTest extends BaseUnitTest {

    private final List<ClientRequest> requests = new ArrayList<>();

    @Mock
    private GitHubAppTokenService app;

    @Mock
    private GitHubInstallations records;

    @Test
    void shouldReadEveryPageOfTheInstallationsAsTheApp() {
        var installations = answering(
                answer(HttpStatus.OK, listing(LongStream.rangeClosed(1, 100))),
                answer(HttpStatus.OK, listing(LongStream.of(101))));

        assertThat(installations.ids())
                .containsExactlyElementsOf(
                        LongStream.rangeClosed(1, 101).boxed().toList());
        assertThat(requests)
                .extracting(request -> request.url().toString())
                .containsExactly(
                        "https://api.github.com/app/installations?per_page=100&page=1",
                        "https://api.github.com/app/installations?per_page=100&page=2");
        assertThat(requests)
                .allSatisfy(request -> assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer app-jwt"));
    }

    @Test
    void shouldTellNoInstallationFromARefusalOfTheRepositoryQuestion() {
        var installations = answering(
                answer(HttpStatus.OK, "{\"id\":7}"),
                answer(HttpStatus.NOT_FOUND, "{}"),
                answer(HttpStatus.FORBIDDEN, "{}"),
                answer(HttpStatus.OK, "{}"));

        assertThat(installations.ofRepository("owner/repository")).contains(7L);
        assertThat(installations.ofRepository("owner/repository")).isEmpty();
        assertThatThrownBy(() -> installations.ofRepository("owner/repository"))
                .isInstanceOf(WebClientResponseException.Forbidden.class);
        assertThatThrownBy(() -> installations.ofRepository("owner/repository"))
                .as("an answer without an ID says nothing about the repository")
                .isInstanceOf(IllegalStateException.class);
        assertThat(requests)
                .extracting(request -> request.url().toString())
                .containsOnly("https://api.github.com/repos/owner/repository/installation");
    }

    @Test
    void shouldCallAnInstallationGoneOnlyWhenGitHubDoesNotKnowIt() {
        var installations = answering();
        when(app.installation(7)).thenThrow(new InstallationNotFoundException(7));
        when(app.installation(8)).thenThrow(new IllegalStateException("GitHub gave no answer"));

        assertThat(installations.exists(7)).isFalse();
        assertThatThrownBy(() -> installations.exists(8)).isInstanceOf(IllegalStateException.class);
    }

    private GitHubAppInstallations answering(ClientResponse... answers) {
        ExchangeFilterFunction github = (request, _) -> {
            requests.add(request);
            return Mono.just(answers[requests.size() - 1]);
        };
        return new GitHubAppInstallations(app, GitHubAppCallsFixture.over(github), records);
    }

    private static ClientResponse answer(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private static String listing(LongStream ids) {
        return ids.mapToObj(id -> "{\"id\":" + id + "}").collect(Collectors.joining(",", "[", "]"));
    }
}
