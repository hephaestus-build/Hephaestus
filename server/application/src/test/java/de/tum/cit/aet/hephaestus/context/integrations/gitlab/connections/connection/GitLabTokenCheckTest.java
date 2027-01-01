package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Account;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

class GitLabTokenCheckTest extends BaseUnitTest {
    private static final String OWN_SERVER = "https://gitlab.own.example.com";

    private final List<String> asked = new ArrayList<>();
    private ExchangeFunction gitlab = request -> Mono.error(new IllegalStateException("The test answers nothing"));
    private List<Long> monitored = List.of();
    /** What GitLab says about the token itself. */
    private ClientResponse.Builder ownToken = json(HttpStatus.OK, "{\"scopes\":[\"api\"]}");

    private final GitLabTokenCheck check = new GitLabTokenCheck(GitLabCallsFixture.answeredBy(
            mock(StoredCredentials.class),
            request -> Mono.defer(() -> request.url().getPath().endsWith("/personal_access_tokens/self")
                    ? Mono.just(ownToken.build())
                    : gitlab.exchange(request))));

    private void answer(HttpStatus status, String body) {
        gitlab = request -> {
            asked.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .build());
        };
    }

    /** Answers the group, and each page of its projects by {@code visibility} and page number. */
    private void answerProjects(Map<String, ClientResponse.Builder> pages) {
        gitlab = request -> {
            var query = UriComponentsBuilder.fromUri(request.url()).build();
            if (request.url().getPath().endsWith("/groups/42")) {
                return Mono.just(json(HttpStatus.OK, "{\"id\":42,\"name\":\"Group\",\"full_path\":\"group\"}")
                        .build());
            }
            var parameters = query.getQueryParams();
            String visibility = parameters.getFirst("visibility");
            String page = (visibility == null ? "all" : visibility) + " " + parameters.getFirst("page");
            asked.add(page);
            return Mono.just(Objects.requireNonNull(pages.get(page), page).build());
        };
    }

    private static ClientResponse.Builder json(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body);
    }

    private static ClientResponse.Builder projects(String nextPage, long... ids) {
        return json(
                        HttpStatus.OK,
                        LongStream.of(ids)
                                .mapToObj(id -> "{\"id\":" + id + "}")
                                .collect(Collectors.joining(",", "[", "]")))
                .header("X-Next-Page", nextPage);
    }

    private void monitored(long... ids) {
        monitored = LongStream.of(ids).boxed().toList();
    }

    private Answer check() {
        return check.check(new Question(OWN_SERVER + "/", "fresh", "42", monitored));
    }

    private void assertConfirmed() {
        assertThat(check()).isInstanceOf(Answer.Confirmed.class);
    }

    private void assertRefused(String reason) {
        assertThat(check())
                .isInstanceOfSatisfying(
                        Answer.Refused.class,
                        refused -> assertThat(refused.reason()).contains(reason));
    }

    private void assertUnanswered() {
        assertThat(check()).isEqualTo(new Answer.Unanswered("GitLab did not confirm this token"));
    }

    private static Question named(@Nullable String accountId, String path, Long... chosen) {
        return new Question(OWN_SERVER, "fresh", accountId, path, List.of(), new LinkedHashSet<>(List.of(chosen)));
    }

    /** Answers each path, still encoded, with a body. Every other path is an error of the test. */
    private void answerPaths(Map<String, ClientResponse.Builder> answers) {
        gitlab = request -> {
            String path = request.url().getRawPath().replace("/api/v4/", "");
            asked.add(path);
            return Mono.just(Objects.requireNonNull(answers.get(path), path).build());
        };
    }

    private static ClientResponse.Builder group(long id, String path) {
        return json(HttpStatus.OK, "{\"id\":" + id + ",\"full_path\":\"" + path + "\"}");
    }

    private static ClientResponse.Builder project(long id, String path) {
        return json(HttpStatus.OK, "{\"id\":" + id + ",\"path_with_namespace\":\"" + path + "\"}");
    }

    @Test
    void shouldNameTheGroupOfANewWorkspaceByItsPath() {
        answerPaths(Map.of("groups/team%2Fsub", group(42L, "team/Sub")));

        assertThat(check.check(named(null, "team/sub")))
                .isEqualTo(new Answer.Confirmed(
                        new GitLabConfig(OWN_SERVER, 42L, null), new Account("team/Sub", AccountType.ORG), List.of()));
    }

    /** The path can belong to another group since the person chose, so only the ID is asked for. */
    @Test
    void shouldFindAChosenGroupByItsIdUnderItsPresentPath() {
        answerPaths(Map.of("groups/42", group(42L, "renamed")));

        assertThat(check.check(named("42", "team")))
                .isInstanceOfSatisfying(
                        Answer.Confirmed.class,
                        confirmed ->
                                assertThat(confirmed.account()).isEqualTo(new Account("renamed", AccountType.ORG)));
    }

    @Test
    void shouldRefuseAPathThatNowNamesAnotherGroup() {
        answerPaths(Map.of("groups/team", group(42L, "moved")));

        assertThat(check.check(named(null, "team")))
                .isEqualTo(new Answer.Refused(
                        "We could not verify the GitLab group. Check that it exists and that the token can read it."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"id\":42}", "{\"full_path\":\"team\"}", "{}"})
    void shouldNotTakeAnAnswerThatNamesNoGroupForAConfirmation(String body) {
        answer(HttpStatus.OK, body);

        assertUnanswered();
    }

    @Test
    void shouldAskForTheGroupWithoutItsProjects() {
        answer(HttpStatus.OK, "{\"id\":42,\"full_path\":\"group\"}");

        assertConfirmed();

        assertThat(asked).singleElement().asString().contains("with_projects=false");
    }

    @Test
    void shouldReportTheChosenProjectsInsideTheGroupInTheirOrder() {
        answerPaths(Map.of(
                "groups/team", group(42L, "team"),
                "projects/12", project(12L, "team/sub/nested"),
                "projects/11", project(11L, "Team/direct")));

        assertThat(check.check(named(null, "team", 12L, 11L)))
                .isInstanceOfSatisfying(
                        Answer.Confirmed.class,
                        confirmed -> assertThat(confirmed.chosen())
                                .containsExactly(
                                        new TokenCheck.Repository(12L, "team/sub/nested"),
                                        new TokenCheck.Repository(11L, "Team/direct")));
    }

    /** A project that is shared into the group keeps its own namespace, and a sibling group can share the prefix. */
    @ParameterizedTest
    @ValueSource(strings = {"other/shared", "team-two/lookalike", "team"})
    void shouldRefuseAChosenProjectOutsideTheGroup(String path) {
        answerPaths(Map.of("groups/team", group(42L, "team"), "projects/21", project(21L, path)));

        assertThat(check.check(named(null, "team", 21L)))
                .isEqualTo(new Answer.Refused("Project 21 is not in group team."));
    }

    @ParameterizedTest
    @CsvSource({
        "UNAUTHORIZED, GitLab does not accept this token.",
        "FORBIDDEN, 'Project 32 was not found, or this token cannot read it.'",
        "NOT_FOUND, 'Project 32 was not found, or this token cannot read it.'",
    })
    void shouldRefuseTheWholeChoiceWhenOneProjectCannotBeRead(HttpStatus refusal, String reason) {
        answerPaths(Map.of(
                "groups/team", group(42L, "team"),
                "projects/31", project(31L, "team/readable"),
                "projects/32", json(refusal, "{}")));

        assertThat(check.check(named(null, "team", 31L, 32L)))
                .isInstanceOfSatisfying(
                        Answer.Refused.class,
                        refused -> assertThat(refused.reason()).startsWith(reason));
    }

    @ParameterizedTest
    @CsvSource({"OK, '{\"id\":99,\"path_with_namespace\":\"team/a\"}'", "OK, '{\"id\":41}'", "OK, ''", "BAD_GATEWAY, {}"
    })
    void shouldNotDecideWhenGitLabMisreportsAChosenProject(HttpStatus status, String body) {
        answerPaths(Map.of("groups/team", group(42L, "team"), "projects/41", json(status, body)));

        assertThat(check.check(named(null, "team", 41L)))
                .isEqualTo(new Answer.Unanswered("GitLab did not confirm this token"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TOO_MANY_REQUESTS", "FORBIDDEN"})
    void shouldTellALimitFromARefusedToken(HttpStatus limited) {
        answerPaths(Map.of("groups/42", json(limited, "{}").header(HttpHeaders.RETRY_AFTER, "90")));

        assertThat(check.check(new Question(OWN_SERVER, "fresh", "42", List.of())))
                .isInstanceOfSatisfying(
                        Answer.Unanswered.class,
                        unanswered -> assertThat(unanswered.limit()).isNotNull());
    }

    @Test
    void shouldPassOnTheLimitThatStopsAChosenProject() {
        answerPaths(Map.of(
                "groups/team", group(42L, "team"),
                "projects/11", json(HttpStatus.TOO_MANY_REQUESTS, "{}").header(HttpHeaders.RETRY_AFTER, "90")));

        assertThat(check.check(named(null, "team", 11L)))
                .isInstanceOfSatisfying(
                        Answer.Unanswered.class,
                        unanswered -> assertThat(unanswered.limit()).isNotNull());
    }

    /** A person tries again at once, and GitLab counts each request during a limit. */
    @Test
    void shouldAskNothingWhileGitLabLimitsTheToken() {
        answerPaths(
                Map.of("groups/42", json(HttpStatus.TOO_MANY_REQUESTS, "{}").header(HttpHeaders.RETRY_AFTER, "90")));
        var question = new Question(OWN_SERVER, "fresh", "42", List.of());

        var first = check.check(question);

        assertThat(check.check(question)).isEqualTo(first);
        assertThat(asked).hasSize(1);
    }

    /**
     * The group's path is not compared: a group renamed on GitLab keeps its ID. No project is available, so none is
     * asked for: a workspace whose projects are all gone still gets a working token.
     */
    @Test
    void shouldAcceptATokenThatReadsTheGroupOnTheServerOfTheConnection() {
        answer(HttpStatus.OK, "{\"id\":42,\"name\":\"Group\",\"full_path\":\"renamed-group\"}");

        assertConfirmed();

        assertThat(asked).containsExactly(OWN_SERVER + "/api/v4/groups/42?with_projects=false Bearer fresh");
    }

    @ParameterizedTest
    @CsvSource({
        "401, does not accept this token",
        "403, Create a token with the api scope",
        "404, cannot read the GitLab group",
    })
    void shouldSayWhyATokenIsRefused(int answered, String reason) {
        answer(HttpStatus.valueOf(answered), "{}");

        assertRefused(reason);
    }

    /** Such a token reads everything that the check asks for, and fails at the first comment. */
    @ParameterizedTest
    @ValueSource(strings = {"[\"read_api\"]", "[\"read_api\",\"self_rotate\"]", "[]"})
    void shouldRefuseATokenThatOnlyReads(String scopes) {
        answer(HttpStatus.OK, "{\"id\":42,\"full_path\":\"group\"}");
        ownToken = json(HttpStatus.OK, "{\"scopes\":" + scopes + "}");

        assertRefused("Create a token with the api scope");
    }

    /** GitLab did not name the scopes, so nobody knows that one is missing. */
    @ParameterizedTest
    @CsvSource({"OK, {}", "FORBIDDEN, {}", "NOT_FOUND, {}"})
    void shouldNotRefuseATokenWhoseScopesGitLabDoesNotName(HttpStatus answered, String body) {
        answer(HttpStatus.OK, "{\"id\":42,\"full_path\":\"group\"}");
        ownToken = json(answered, body);

        assertConfirmed();
    }

    @ParameterizedTest
    @ValueSource(strings = {"TOO_MANY_REQUESTS", "FORBIDDEN"})
    void shouldPassOnTheLimitThatStopsTheReadOfTheScopes(HttpStatus limited) {
        answer(HttpStatus.OK, "{\"id\":42,\"full_path\":\"group\"}");
        ownToken = json(limited, "{}").header(HttpHeaders.RETRY_AFTER, "90");

        assertThat(check())
                .isInstanceOfSatisfying(
                        Answer.Unanswered.class,
                        unanswered -> assertThat(unanswered.limit()).isNotNull());
    }

    @Test
    void shouldNotDecideWhenGitLabFailsToNameTheScopes() {
        answer(HttpStatus.OK, "{\"id\":42,\"full_path\":\"group\"}");
        ownToken = json(HttpStatus.BAD_GATEWAY, "{}");

        assertUnanswered();
    }

    /**
     * A replacement and a reconnect ask by the ID, and a new workspace by the path. A 404 is about the group, so there
     * each has its own sentence.
     */
    @ParameterizedTest
    @CsvSource({
        "UNAUTHORIZED, GitLab does not accept this token.",
        "FORBIDDEN, This token does not have enough rights in GitLab. Create a token with the api scope",
    })
    void shouldSayTheSameOfARefusedTokenForAReplacementAndForANewWorkspace(HttpStatus refusal, String reason) {
        answer(refusal, "{}");

        assertRefused(reason);
        assertThat(check.check(named(null, "group"))).isEqualTo(check());
        assertThat(check.check(named(null, "group", 11L))).isEqualTo(check());
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 503})
    void shouldNotBlameTheTokenWhenGitLabFails(int answered) {
        answer(HttpStatus.valueOf(answered), "{}");

        assertUnanswered();
    }

    @Test
    void shouldNotTakeAnAnswerAboutAnotherGroupAsConfirmation() {
        answer(HttpStatus.OK, "{\"id\":43,\"name\":\"Other\",\"full_path\":\"other\"}");

        assertUnanswered();
    }

    @Test
    void shouldRefuseATokenThatReadsTheGroupButNoneOfItsMonitoredProjects() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects(""), "all 1", projects("")));

        assertRefused("cannot read the projects that this workspace monitors");
    }

    /** Everyone can read a public project, so it does not show that the token has access. */
    @Test
    void shouldRefuseATokenThatReadsOnlyThePublicOnesOfTheMonitoredProjects() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects("", 9L), "all 1", projects("", 1L, 9L)));

        assertRefused("cannot read the projects that this workspace monitors");
    }

    /** One is enough: a project that was deleted on GitLab must not block every new token. */
    @Test
    void shouldAcceptATokenThatReadsOnePrivateMonitoredProjectOnALaterPage() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects("2", 8L, 9L), "private 2", projects("", 2L)));

        assertConfirmed();

        assertThat(asked).containsExactly("private 1", "private 2");
    }

    @Test
    void shouldAcceptATokenThatReadsEveryMonitoredProjectWhenNoneIsPrivate() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects(""), "all 1", projects("2", 1L), "all 2", projects("", 2L)));

        assertConfirmed();
    }

    @Test
    void shouldNotDecideFromAListThatDoesNotSayWhereItEnds() {
        monitored(1L);
        answerProjects(Map.of("private 1", json(HttpStatus.OK, "[]"), "all 1", projects("")));

        assertUnanswered();
    }

    @Test
    void shouldNotDecideWhenGitLabDoesNotListTheProjects() {
        monitored(1L);
        answerProjects(Map.of("private 1", json(HttpStatus.SERVICE_UNAVAILABLE, "{}")));

        assertUnanswered();
    }

    /** Without a check the replacement answers 409 and stores nothing, as {@code ConnectionTokenReplacementTest} shows. */
    @ParameterizedTest
    @CsvSource({"true, 1", "false, 0"})
    void shouldCheckTokensOnlyWhileGitLabIsOnForTheServer(boolean enabled, int checks) {
        new ApplicationContextRunner()
                .withBean(GitLabClient.class, () -> mock(GitLabClient.class))
                .withUserConfiguration(GitLabTokenCheck.class, GitLabTokenValidationService.class)
                .withBean(GitLabServers.class, () -> mock(GitLabServers.class))
                .withPropertyValues("hephaestus.integration.gitlab.enabled=" + enabled)
                .run(context ->
                        assertThat(context.getBeansOfType(TokenCheck.class)).hasSize(checks));
    }
}
