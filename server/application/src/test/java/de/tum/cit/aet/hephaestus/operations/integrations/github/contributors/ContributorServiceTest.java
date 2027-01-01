package de.tum.cit.aet.hephaestus.operations.integrations.github.contributors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.operations.contributors.ContributorDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

class ContributorServiceTest extends BaseUnitTest {
    private final MutableClock clock = MutableClock.atFixedInstant();

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void shouldNotRequestContributorsWithoutToken(@Nullable String token) {
        ExchangeFilterFunction github = (request, _) -> {
            throw new AssertionError("Contributor fetching must be disabled without a token");
        };
        var service = new ContributorService(GitHubCallsFixture.ofServerWith(token, github), clock);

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
        ExchangeFilterFunction github = (request, _) -> {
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
        };
        var service = new ContributorService(GitHubCallsFixture.ofServerWith("test-token", github), clock);

        assertThat(service.getGlobalContributors())
                .extracting(ContributorDTO::name)
                .containsExactly("Full Name", "Full Name", "linus", "margaret");
        assertThat(asked).containsExactly("/users/ada", "/users/grace");
    }

    @Test
    void shouldAskAgainAfterOneMinuteWhenANameIsMissing() {
        var asked = new ArrayList<String>();
        var failures = new HashMap<>(Map.of("/users/ada", HttpStatus.BAD_GATEWAY));
        var service = service(asked, failures);
        assertThat(service.getGlobalContributors())
                .extracting(ContributorDTO::name)
                .containsExactly("ada", "grace");
        failures.clear();

        clock.advance(Duration.ofSeconds(59));
        assertThat(service.getGlobalContributors())
                .extracting(ContributorDTO::name)
                .containsExactly("ada", "grace");
        clock.advance(Duration.ofSeconds(2));
        assertThat(service.getGlobalContributors())
                .extracting(ContributorDTO::name)
                .containsExactly("Full Name", "Full Name");
    }

    @Test
    void shouldAskAgainAfterOneMinuteWhenTheListIsMissing() {
        var failures = new HashMap<>(
                Map.of("/repos/hephaestus-build/Hephaestus/contributors", HttpStatus.INTERNAL_SERVER_ERROR));
        var service = service(new ArrayList<>(), failures);
        assertNoList(service::getGlobalContributors);
        failures.clear();

        clock.advance(Duration.ofSeconds(59));
        assertNoList(service::getGlobalContributors);
        clock.advance(Duration.ofSeconds(2));
        assertThat(service.getGlobalContributors()).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/repos/hephaestus-build/Hephaestus/contributors", "/users/ada"})
    void shouldKeepTheLastCompleteListWhenGitHubDoesNotAnswerLater(String path) {
        var failures = new HashMap<String, HttpStatus>();
        var service = service(new ArrayList<>(), failures);
        var complete = service.getGlobalContributors();
        failures.put(path, HttpStatus.BAD_GATEWAY);

        clock.advance(Duration.ofMinutes(61));

        assertThat(complete).extracting(ContributorDTO::name).containsExactly("Full Name", "Full Name");
        assertThat(service.getGlobalContributors()).isEqualTo(complete);
    }

    /** An empty list would read as if nobody had contributed. */
    private static void assertNoList(ThrowingCallable visit) {
        assertThatThrownBy(visit)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    /** A person whom GitHub does not know has no name to wait for. */
    @Test
    void shouldKeepACompletePageForOneHour() {
        var asked = new ArrayList<String>();
        var service = service(asked, Map.of("/users/ada", HttpStatus.NOT_FOUND));
        service.getGlobalContributors();
        asked.clear();

        clock.advance(Duration.ofMinutes(59));
        service.getGlobalContributors();
        assertThat(asked).isEmpty();
        clock.advance(Duration.ofMinutes(2));
        service.getGlobalContributors();
        assertThat(asked).containsExactly("/users/ada", "/users/grace");
    }

    @Test
    void shouldLoadThePageOnceForTwoVisitorsAlsoWhenGitHubGivesNoList() throws Exception {
        var requests = new AtomicInteger();
        var loading = new CountDownLatch(1);
        var answer = new CountDownLatch(1);
        var service = new ContributorService(
                GitHubCallsFixture.ofServerWith("test-token", breaksOffAfter(answer, loading, requests)),
                Clock.systemUTC());
        var first = new FutureTask<>(service::getGlobalContributors);
        var second = new FutureTask<>(service::getGlobalContributors);

        Thread.ofPlatform().start(first);
        assertThat(loading.await(10, TimeUnit.SECONDS)).isTrue();
        var waiting = Thread.ofPlatform().start(second);
        await().until(() -> waiting.getState() == Thread.State.TIMED_WAITING);
        answer.countDown();

        assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
        int ofTheFirst = requests.get();
        assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
        assertThat(requests).hasValue(ofTheFirst);
    }

    /** The clock of the test is behind the real time, so a visitor who waits has no time left. */
    @Test
    void shouldGiveNoListToAVisitorWhoseTimeEndsBeforeTheLoadOfAnother() throws Exception {
        var loading = new CountDownLatch(1);
        var answer = new CountDownLatch(1);
        var service = new ContributorService(
                GitHubCallsFixture.ofServerWith("test-token", breaksOffAfter(answer, loading, new AtomicInteger())),
                clock);
        var first = new FutureTask<>(service::getGlobalContributors);
        Thread.ofPlatform().start(first);
        assertThat(loading.await(10, TimeUnit.SECONDS)).isTrue();

        assertNoList(service::getGlobalContributors);
        assertThat(first).isNotDone();

        answer.countDown();
        assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
    }

    private static ExchangeFilterFunction breaksOffAfter(
            CountDownLatch answer, CountDownLatch loading, AtomicInteger requests) {
        return (_, _) -> Mono.fromCallable(() -> {
            requests.incrementAndGet();
            loading.countDown();
            answer.await();
            throw new IOException("The connection broke off");
        });
    }

    /** Two people contributed. GitHub gives a name for each address that {@code failures} does not name. */
    private ContributorService service(List<String> asked, Map<String, HttpStatus> failures) {
        ExchangeFilterFunction github = (request, _) -> {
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
        };
        return new ContributorService(GitHubCallsFixture.ofServerWith("test-token", github), clock);
    }

    @Test
    void shouldFetchContributorsFromCurrentRepositoryWhenTokenConfigured() {
        var requests = new ArrayList<URI>();
        ExchangeFilterFunction github = (request, _) -> {
            requests.add(request.url());
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer test-token");
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("[]")
                    .build());
        };
        var service = new ContributorService(GitHubCallsFixture.ofServerWith("test-token", github), clock);

        assertThat(service.getGlobalContributors()).isEmpty();
        assertThat(requests)
                .containsExactly(URI.create(
                        "https://api.github.com/repos/hephaestus-build/Hephaestus/contributors?per_page=100"));
    }
}
