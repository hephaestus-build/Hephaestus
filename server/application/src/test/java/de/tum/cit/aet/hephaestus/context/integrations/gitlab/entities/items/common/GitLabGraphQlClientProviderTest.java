package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** How a job paces its pages by what GitLab last said about the token. */
class GitLabGraphQlClientProviderTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final int LOW = GitLabSyncConstants.CRITICAL_REMAINING_THRESHOLD - 1;

    private final GitLabCalls gitlab = mock(GitLabCalls.class);
    private final GitLabGraphQlClientProvider provider = new GitLabGraphQlClientProvider(gitlab);

    @Test
    void shouldGoOnBeforeGitLabNamedACount() throws InterruptedException {
        when(gitlab.limitOf(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(waited()).isLessThan(Duration.ofSeconds(1));
        assertThat(provider.getRateLimitRemaining(WORKSPACE)).isEqualTo(GitLabSyncConstants.DEFAULT_RATE_LIMIT);
    }

    @Test
    void shouldWaitForTheNewWindowWhenTheCountIsNearlySpent() throws InterruptedException {
        said(LOW, Instant.now().plusSeconds(2));

        assertThat(waited()).isBetween(Duration.ofMillis(1500), Duration.ofSeconds(10));
        assertThat(provider.getRateLimitRemaining(WORKSPACE)).isEqualTo(LOW);
    }

    @Test
    void shouldNotWaitWithEnoughCallsLeftOrAfterTheWindowEnded() throws InterruptedException {
        said(GitLabSyncConstants.CRITICAL_REMAINING_THRESHOLD, Instant.now().plusSeconds(60));
        assertThat(waited()).isLessThan(Duration.ofSeconds(1));

        said(LOW, Instant.now().minusSeconds(1));
        assertThat(waited()).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void shouldCountAllCallsAgainInANewWindow() {
        said(null, null);

        assertThat(provider.getRateLimitRemaining(WORKSPACE)).isEqualTo(2000);
    }

    @Test
    void shouldGiveTheTimeOfAnAnswerByTheClockOfGitLab() {
        var dates = new ArrayDeque<>(List.of("Thu, 01 Jan 2026 12:00:00 GMT", "", "yesterday"));
        var calls = GitLabCallsFixture.answeredBy(
                WORKSPACE,
                "https://gitlab.example.test",
                "synthetic-token",
                request -> Mono.fromSupplier(() -> {
                    var answer = ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body("{\"data\":{\"project\":null}}");
                    String date = dates.remove();
                    return (date.isEmpty() ? answer : answer.header(HttpHeaders.DATE, date)).build();
                }));
        var answeredAt = new ArrayList<Instant>();
        var client = new GitLabGraphQlClientProvider(calls).forScope(WORKSPACE, Duration.ofSeconds(5), answeredAt::add);

        for (int read = 0; read < 3; read++)
            client.document("query Synthetic { project { id } }").execute().block();

        assertThat(answeredAt)
                .as("an answer without a readable time gives none")
                .containsExactly(Instant.parse("2026-01-01T12:00:00Z"));
    }

    private void said(@Nullable Integer remaining, @Nullable Instant reset) {
        when(gitlab.limitOf(WORKSPACE))
                .thenReturn(Optional.of(new RateLimitSnapshot(2000, remaining, reset, Instant.now(), null)));
    }

    private Duration waited() throws InterruptedException {
        var began = Instant.now();
        provider.waitIfRateLimitLow(WORKSPACE);
        return Duration.between(began, Instant.now());
    }
}
