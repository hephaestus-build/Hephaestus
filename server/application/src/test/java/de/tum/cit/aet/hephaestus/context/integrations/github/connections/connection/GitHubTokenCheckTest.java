package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.LONG;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Account;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

class GitHubTokenCheckTest extends BaseUnitTest {
    private static final String TOKEN = "synthetic-replacement-token";

    private final Map<String, Mono<ClientResponse>> answers = new HashMap<>();
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() {
        answers.put("/user", answer(HttpStatus.OK, "{\"id\":5}"));
    }

    private static Mono<ClientResponse> answer(HttpStatus status, String body, String... headers) {
        var response = ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body);
        for (int index = 0; index < headers.length; index += 2) response.header(headers[index], headers[index + 1]);
        return Mono.just(response.build());
    }

    private void repository(long id, Mono<ClientResponse> answer) {
        answers.put("/repositories/" + id, answer);
    }

    private static Mono<ClientResponse> readable(long id) {
        return answer(HttpStatus.OK, "{\"id\":" + id + ",\"full_name\":\"org/project\"}");
    }

    private static Mono<ClientResponse> notFound() {
        return answer(HttpStatus.NOT_FOUND, "{\"message\":\"Not Found\"}");
    }

    private Answer check(String serverUrl, Duration limit, long... monitored) {
        ExchangeFilterFunction github = (request, _) -> {
            assertThat(request.url().getHost()).isEqualTo("api.github.com");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + TOKEN);
            String path = request.url().getPath();
            asked.add(path);
            return answers.getOrDefault(path, Mono.error(new AssertionError("Unexpected request to " + path)));
        };
        return new GitHubTokenCheck(GitHubCallsFixture.over(github, "the token of a connection"), limit)
                .check(new Question(
                        serverUrl, TOKEN, null, LongStream.of(monitored).boxed().toList()));
    }

    private Answer check(long... monitored) {
        return check("https://github.com", Duration.ofSeconds(5), monitored);
    }

    private void assertConfirmed(long... monitored) {
        assertThat(check(monitored)).isEqualTo(new Answer.Confirmed(new GitHubPatConfig(null)));
    }

    private void assertRefused(String reason, long... monitored) {
        assertThat(check(monitored))
                .isInstanceOfSatisfying(
                        Answer.Refused.class,
                        refused ->
                                assertThat(refused.reason()).startsWith(reason).doesNotContain(TOKEN));
    }

    private static void assertUnanswered(Answer answer) {
        assertThat(answer).isEqualTo(new Answer.Unanswered("GitHub did not confirm this token"));
    }

    @Test
    void shouldAcceptATokenThatReadsOneOfTheRepositoriesAndAskForNoMore() {
        long[] monitored = LongStream.rangeClosed(1, 20).toArray();
        for (long id : monitored) repository(id, id == 2L ? readable(id) : Mono.never());

        assertConfirmed(monitored);

        // Reads can still arrive after the answer. A copy holds the list's lock, an assertion's iteration does not.
        assertThat(List.copyOf(asked)).startsWith("/user").hasSizeLessThanOrEqualTo(1 + GitHubTokenCheck.READS_AT_ONCE);
    }

    /** A slow repository does not hold up the one that shows that the token has access. */
    @Test
    void shouldAcceptATokenWhileAnotherRepositoryHasNoAnswerYet() {
        repository(1L, Mono.never());
        repository(2L, readable(2L));

        assertConfirmed(1L, 2L);
    }

    @Test
    void shouldRefuseATokenThatReadsNoneOfSeveralHundredRepositories() {
        long[] monitored = LongStream.rangeClosed(1, 300).toArray();
        var open = new AtomicInteger();
        var mostOpen = new AtomicInteger();
        for (long id : monitored) {
            repository(id, Mono.defer(() -> {
                mostOpen.accumulateAndGet(open.incrementAndGet(), Math::max);
                return Mono.delay(Duration.ofMillis(5)).then(notFound()).doOnNext(_ -> open.decrementAndGet());
            }));
        }

        assertRefused("This token reads none of the repositories of this workspace.", monitored);

        assertThat(asked).hasSize(301);
        assertThat(mostOpen).hasValue(GitHubTokenCheck.READS_AT_ONCE);
    }

    /** GitHub answers 403 for a repository of an organization that this token has no single sign-on for. */
    @Test
    void shouldRefuseATokenThatReadsNoneOfTheRepositories() {
        repository(1L, notFound());
        repository(2L, answer(HttpStatus.FORBIDDEN, "{\"message\":\"Resource protected by organization SAML\"}"));

        assertRefused("This token reads none of the repositories of this workspace.", 1L, 2L);
    }

    /** A workspace whose repositories are all gone, or that has none yet, still gets a working token. */
    @Test
    void shouldAskOnlyForTheAccountWhenNoRepositoryIsAvailable() {
        assertConfirmed();

        assertThat(asked).containsExactly("/user");
    }

    @ParameterizedTest
    @CsvSource({
        "UNAUTHORIZED, GitHub does not accept this token.",
        "FORBIDDEN, GitHub names no account for this token. Use a personal access token.",
    })
    void shouldSayWhyGitHubNamesNoAccount(HttpStatus github, String reason) {
        answers.put("/user", answer(github, "{}"));

        assertRefused(reason, 1L);

        assertThat(asked).containsExactly("/user");
    }

    private static void assertLimited(Answer answer) {
        assertThat(answer).isInstanceOfSatisfying(Answer.Unanswered.class, unanswered -> {
            assertThat(unanswered.reason()).isEqualTo("GitHub limits requests and did not confirm this token");
            assertThat(unanswered.limit())
                    .isNotNull()
                    .extracting(limit -> limit.waitSeconds(Instant.now()))
                    .asInstanceOf(LONG)
                    .isBetween(80L, 90L);
        });
    }

    @Test
    void shouldPassOnTheWaitThatGitHubNames() {
        answers.put("/user", answer(HttpStatus.TOO_MANY_REQUESTS, "{}", HttpHeaders.RETRY_AFTER, "90"));

        assertLimited(check(1L));
        assertLimited(checkAccount(HttpStatus.TOO_MANY_REQUESTS, "{}", HttpHeaders.RETRY_AFTER, "90"));

        assertThat(asked).containsExactly("/user", "/users/octo");
    }

    @Test
    void shouldSendNothingWhileGitHubLimitsTheToken() {
        ExchangeFilterFunction github = (request, _) -> {
            asked.add(request.url().getPath());
            return answer(HttpStatus.TOO_MANY_REQUESTS, "{}", HttpHeaders.RETRY_AFTER, "90");
        };
        var check = new GitHubTokenCheck(
                GitHubCallsFixture.over(github, "the token of a connection"), Duration.ofSeconds(5));
        var question = new Question("https://github.com", TOKEN, null, List.of(1L));

        assertLimited(check.check(question));
        assertLimited(check.check(question));

        assertThat(asked).containsExactly("/user");
    }

    @Test
    void shouldNotBlameTheTokenWhenGitHubFails() {
        answers.put("/user", answer(HttpStatus.SERVICE_UNAVAILABLE, "{}"));

        assertUnanswered(check(1L));

        assertThat(asked).containsOnly("/user");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "not json", ""})
    void shouldNotTakeAnUnreadableAccountForAConfirmation(String body) {
        answers.put("/user", answer(HttpStatus.OK, body));

        assertUnanswered(check());
    }

    /** The repositories after the limit could be readable, so what came before it says nothing about the token. */
    @ParameterizedTest
    @CsvSource({"TOO_MANY_REQUESTS, {}", "FORBIDDEN, '{\"message\":\"You have exceeded a secondary rate limit\"}'"})
    void shouldNotSayThatTheTokenReadsNothingWhenGitHubLimitsTheCheck(HttpStatus limited, String body) {
        repository(1L, notFound());
        repository(2L, answer(limited, body, HttpHeaders.RETRY_AFTER, "90"));

        repository(3L, Mono.never());

        assertLimited(check(1L, 2L, 3L));
    }

    @Test
    void shouldEndTheReadsOnTheirWayAndStartNoMoreWhenGitHubLimitsTheCheck() {
        long[] monitored = LongStream.rangeClosed(1, 20).toArray();
        var ended = new AtomicInteger();
        for (long id : monitored) repository(id, Mono.<ClientResponse>never().doOnCancel(ended::incrementAndGet));
        repository(
                3L,
                Mono.delay(Duration.ofMillis(200))
                        .then(answer(HttpStatus.TOO_MANY_REQUESTS, "{}", HttpHeaders.RETRY_AFTER, "90")));

        assertLimited(check(monitored));

        assertThat(asked).hasSize(1 + GitHubTokenCheck.READS_AT_ONCE);
        await().untilAsserted(() -> assertThat(ended).hasValue(GitHubTokenCheck.READS_AT_ONCE - 1));
    }

    /** The account takes a part of the time, so the check ends before the read of the repository does. */
    @Test
    void shouldNotSayThatTheTokenReadsNothingWhenTheTimeEndsBeforeTheLastRepository() {
        answers.put("/user", Mono.delay(Duration.ofMillis(150)).then(answer(HttpStatus.OK, "{\"id\":5}")));
        repository(1L, notFound());
        repository(2L, Mono.never());
        repository(3L, notFound());

        assertUnanswered(check("https://github.com", Duration.ofMillis(400), 1L, 2L, 3L));
    }

    @ParameterizedTest
    @CsvSource({"SERVICE_UNAVAILABLE, {}", "OK, '{\"id\":99}'", "OK, not json", "OK, ''"})
    void shouldNotSayThatTheTokenReadsNothingWhenOneRepositoryHasNoAnswer(HttpStatus status, String body) {
        repository(1L, answer(status, body));
        repository(2L, notFound());

        assertUnanswered(check(1L, 2L));
    }

    @Test
    void shouldAskForTheNextRepositoryWhenOneHasNoAnswer() {
        repository(1L, answer(HttpStatus.SERVICE_UNAVAILABLE, "{}"));
        repository(2L, readable(2L));

        assertConfirmed(1L, 2L);
    }

    @Test
    void shouldNotSendATokenForAnotherServerToGitHub() {
        assertThat(check("https://github.enterprise.example.test", Duration.ofSeconds(5), 1L))
                .isInstanceOf(Answer.Refused.class);

        assertThat(asked).isEmpty();
    }

    private Answer checkAccount(HttpStatus status, String body, String... headers) {
        answers.put("/users/octo", answer(status, body, headers));
        return checkAccount(null);
    }

    private Answer checkAccount(@Nullable String id) {
        ExchangeFilterFunction github = (request, _) -> {
            asked.add(request.url().getPath());
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + TOKEN);
            return Objects.requireNonNull(answers.get(request.url().getPath()));
        };
        return new GitHubTokenCheck(GitHubCallsFixture.over(github, "the token of a connection"), Duration.ofSeconds(5))
                .check(new Question("https://github.com", TOKEN, id, "octo", List.of(), Set.of()));
    }

    /** A person stored as an organization would keep their name after their erasure, so GitHub decides the type. */
    @ParameterizedTest
    @CsvSource({"Organization, ORG", "User, USER"})
    void shouldTakeTheTypeOfTheNamedAccountFromGitHub(String type, AccountType expected) {
        assertThat(checkAccount(HttpStatus.OK, "{\"id\":42,\"type\":\"" + type + "\"}"))
                .isEqualTo(
                        new Answer.Confirmed(new GitHubPatConfig(null, 42L), new Account("octo", expected), List.of()));

        assertThat(asked).containsExactly("/users/octo");
    }

    /** The login "octo" belongs to somebody else since then, and nothing asks for it. */
    @Test
    void shouldFindTheStoredAccountUnderItsPresentLogin() {
        answers.put("/user/42", answer(HttpStatus.OK, "{\"id\":42,\"login\":\"octo-labs\",\"type\":\"Organization\"}"));

        assertThat(checkAccount("42"))
                .isEqualTo(new Answer.Confirmed(
                        new GitHubPatConfig(null, 42L), new Account("octo-labs", AccountType.ORG), List.of()));

        assertThat(asked).containsExactly("/user/42");
    }

    @Test
    void shouldSayThatTheStoredAccountIsGone() {
        answers.put("/user/42", notFound());

        assertThat(checkAccount("42"))
                .isEqualTo(new Answer.Refused("GitHub no longer has the account octo of this workspace,"
                        + " so this workspace cannot connect to it again."));
    }

    @Test
    void shouldNotConfirmTheStoredAccountWithoutItsPresentLogin() {
        answers.put("/user/42", answer(HttpStatus.OK, "{\"id\":42,\"type\":\"Organization\"}"));

        assertUnanswered(checkAccount("42"));
    }

    @ParameterizedTest
    @CsvSource({
        "UNAUTHORIZED, GitHub does not accept this token",
        "FORBIDDEN, GitHub does not let this token read octo",
        "NOT_FOUND, GitHub has no organization or person with the name octo",
    })
    void shouldSayWhyItRefusesTheNamedAccount(HttpStatus github, String reason) {
        assertThat(checkAccount(github, "{}"))
                .isInstanceOfSatisfying(
                        Answer.Refused.class,
                        refused -> assertThat(refused.reason()).startsWith(reason));
    }

    /** A replacement asks for the account of the token, and a new workspace for the named one. */
    @Test
    void shouldSayTheSameOfATokenThatGitHubDoesNotAcceptForAReplacementAndForANewWorkspace() {
        answers.put("/user", answer(HttpStatus.UNAUTHORIZED, "{}"));

        assertThat(checkAccount(HttpStatus.UNAUTHORIZED, "{}"))
                .isInstanceOf(Answer.Refused.class)
                .isEqualTo(check());
    }

    @ParameterizedTest
    @CsvSource({"SERVICE_UNAVAILABLE, {}", "OK, {}", "OK, '{\"id\":42}'", "OK, not json"})
    void shouldNotTakeAnUnreadableNamedAccountForAConfirmation(HttpStatus github, String body) {
        assertUnanswered(checkAccount(github, body));
    }
}
