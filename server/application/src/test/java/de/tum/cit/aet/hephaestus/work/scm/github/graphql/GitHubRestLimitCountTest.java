package de.tum.cit.aet.hephaestus.work.scm.github.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.credentials.GitHubCredentialRefusalFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class GitHubRestLimitCountTest extends BaseUnitTest {

    @ParameterizedTest
    @CsvSource({
        "429, Retry-After, 60, Too many requests, 1",
        "403, Retry-After, 60, Forbidden, 1",
        "403, X-RateLimit-Remaining, 0, Forbidden, 1",
        "403, X-RateLimit-Remaining, 4000, You have exceeded a secondary rate limit, 1",
        "403, X-RateLimit-Remaining, 4000, Resource not accessible by integration, 0",
        "200, X-RateLimit-Remaining, 0, The last call of the budget, 0"
    })
    void shouldCountEachLimitThatGitHubSendsAndHandTheAnswerOn(
            int status, String header, String value, String body, int limits) {
        var metrics = new SimpleMeterRegistry();
        var github = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                        .header(header, value)
                        .body(body)
                        .build()));
        var client = new GitHubGraphQlConfig(metrics, Clock.systemUTC())
                .gitHubGraphQlWebClient(
                        JsonMapper.builder().build(),
                        github,
                        new GitHubCredentialRefusalFilter(mock(ConnectionProblemRecorder.class)));

        var answer = client.get()
                .uri("https://github.example.test/user/1")
                .exchangeToMono(response -> response.toEntity(String.class))
                .block(Duration.ofSeconds(5));

        assertThat(answer).isNotNull();
        assertThat(answer.getStatusCode().value()).isEqualTo(status);
        assertThat(answer.getHeaders().getFirst(header)).isEqualTo(value);
        assertThat(answer.getBody()).isEqualTo(body);
        assertThat(metrics.counter("github.sync.errors.total", "category", "rate_limited")
                        .count())
                .isEqualTo(limits);
    }
}
