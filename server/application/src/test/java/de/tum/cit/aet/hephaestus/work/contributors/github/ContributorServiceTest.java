package de.tum.cit.aet.hephaestus.work.contributors.github;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contributors.ContributorDTO;
import de.tum.cit.aet.hephaestus.work.contributors.ContributorProperties;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class ContributorServiceTest extends BaseUnitTest {
    private final MutableClock clock = MutableClock.atFixedInstant();

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void shouldNotRequestContributorsWithoutToken(@Nullable String token) {
        var builder = WebClient.builder().exchangeFunction(request -> {
            throw new AssertionError("Contributor fetching must be disabled without a token");
        });
        var service = new ContributorService(
                GitHubCallsFixture.over(builder, "unused"), new ContributorProperties(token), clock);

        assertThat(service.getGlobalContributors()).isEmpty();
    }

    @Test
    void shouldLeaveOutTheOtherNamesWhenGitHubDoesNotAnswerForOne() {
        var asked = new ArrayList<String>();
        var service = service(asked, Map.of("/users/ada", HttpStatus.BAD_GATEWAY));

        var contributors = service.getGlobalContributors();

        assertThat(contributors).extracting(ContributorDTO::login).containsExactly("ada", "grace");
        assertThat(contributors).extracting(ContributorDTO::name).containsExactly("ada", "grace");
        assertThat(asked).containsOnly("/users/ada");
    }

    @Test
    void shouldAskForTheNextNameWhenGitHubHasNoUserForOne() {
        var asked = new ArrayList<String>();
        var service = service(asked, Map.of("/users/ada", HttpStatus.NOT_FOUND));

        assertThat(service.getGlobalContributors())
                .extracting(ContributorDTO::name)
                .containsExactly("ada", "Full Name");
        assertThat(asked).containsExactly("/users/ada", "/users/grace");
    }

    /** GitHub needs 12 seconds for the list and for each name, and the page has 30 seconds. */
    @Test
    void shouldLeaveOutTheOtherNamesWhenTheTimeOfThePageEnds() {
        var asked = new ArrayList<String>();
        var builder = WebClient.builder().exchangeFunction(request -> {
            clock.advance(Duration.ofSeconds(12));
            String path = request.url().getPath();
            if (path.startsWith("/users/")) asked.add(path);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body(path.startsWith("/users/") ? "{\"name\":\"Full Name\"}" : """
                            [{"id":1,"login":"ada","contributions":9},{"id":2,"login":"grace","contributions":4},
                             {"id":3,"login":"linus","contributions":3},{"id":4,"login":"margaret","contributions":2}]
                            """)
                    .build());
        });
        var service = new ContributorService(
                GitHubCallsFixture.over(builder, "unused"), new ContributorProperties("test-token"), clock);

        assertThat(service.getGlobalContributors())
                .extracting(ContributorDTO::name)
                .containsExactly("Full Name", "Full Name", "linus", "margaret");
        assertThat(asked).containsExactly("/users/ada", "/users/grace");
    }

    /** Two people contributed. GitHub gives a name for each address that {@code failures} does not name. */
    private ContributorService service(List<String> asked, Map<String, HttpStatus> failures) {
        var builder = WebClient.builder().exchangeFunction(request -> {
            String path = request.url().getPath();
            if (path.startsWith("/users/")) asked.add(path);
            var status = failures.getOrDefault(path, HttpStatus.OK);
            String body = path.startsWith("/users/") ? "{\"name\":\"Full Name\"}" : """
                    [{"id":1,"login":"ada","contributions":9},{"id":2,"login":"grace","contributions":4}]
                    """;
            return Mono.just(ClientResponse.create(status)
                    .header("Content-Type", "application/json")
                    .body(body)
                    .build());
        });
        return new ContributorService(
                GitHubCallsFixture.over(builder, "unused"), new ContributorProperties("test-token"), clock);
    }

    @Test
    void shouldFetchContributorsFromCurrentRepositoryWhenTokenConfigured() {
        var requests = new ArrayList<URI>();
        var builder = WebClient.builder().exchangeFunction(request -> {
            requests.add(request.url());
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("[]")
                    .build());
        });
        var service = new ContributorService(
                GitHubCallsFixture.over(builder, "unused"), new ContributorProperties("test-token"), clock);

        assertThat(service.getGlobalContributors()).isEmpty();
        assertThat(requests)
                .containsExactly(URI.create(
                        "https://api.github.com/repos/hephaestus-build/Hephaestus/contributors?per_page=100"));
    }
}
