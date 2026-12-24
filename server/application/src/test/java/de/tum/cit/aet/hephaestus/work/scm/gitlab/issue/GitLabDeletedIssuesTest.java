package de.tum.cit.aet.hephaestus.work.scm.gitlab.issue;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture.AUTHOR_NATIVE_ID;
import static de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture.ISSUE_NATIVE_ID;
import static de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture.NAME;
import static de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture.NATIVE_ID;
import static de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture.NUMBER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture.Answer;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ProvenDeletions;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;

class GitLabDeletedIssuesTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final String PROJECT = "/api/v4/projects/" + NATIVE_ID;
    private static final String ISSUE = "gid://gitlab/Issue/" + ISSUE_NATIVE_ID + " " + NAME + " " + NUMBER
            + " gid://gitlab/User/" + AUTHOR_NATIVE_ID;
    private static final Answer SHOWN = project(NATIVE_ID, NAME, "enabled", 15, null);
    private static final String TOKEN = "/api/v4/personal_access_tokens/self";
    private static final Answer REFUSED = Answer.of(404);
    private static final Answer ABSENT = absent("active");

    private static final Answer API = Answer.of(200, "{\"scopes\":[\"api\",\"self_rotate\"]}");

    private final DeletedIssuesFixture fixture = new DeletedIssuesFixture();

    @BeforeEach
    void giveTheTokenItsScope() {
        fixture.answer(TOKEN, API);
    }

    /** Each role that sees the confidential issues of the project, given in the project or in its group. */
    @ParameterizedTest
    @CsvSource(nullValues = "none", textBlock = """
            enabled, 15, none
            enabled, 10, 20
            private, none, 50
            """)
    void shouldEraseAnIssueThatIsAbsentForARoleThatSeesEveryIssue(
            String issues, @Nullable Integer inProject, @Nullable Integer inGroup) {
        fixture.answer(PROJECT, project(NATIVE_ID, NAME, issues, inProject, inGroup));
        fixture.answer(ISSUE, ABSENT);

        var found = erase(false, true);

        assertThat(found.numbers()).containsExactly(NUMBER);
        assertThat(found.complete()).isTrue();
        fixture.verifyErased(true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"blocked", "ldap_blocked", "blocked_pending_approval", "deactivated"})
    void shouldEraseAnAbsentIssueOfAPersonWhoseWorkGitLabShows(String state) {
        fixture.answer(PROJECT, SHOWN);
        fixture.answer(ISSUE, absent(state));

        assertThat(erase(false, true).numbers()).containsExactly(NUMBER);
        fixture.verifyErased(true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Issue", "Incident", "TASK"})
    void shouldEraseAnAbsentIssueOfATypeThatGitLabShows(String type) {
        fixture.missing(AUTHOR_NATIVE_ID, type);
        fixture.answer(PROJECT, SHOWN);
        fixture.answer(ISSUE, ABSENT);

        assertThat(erase(false, true).numbers()).containsExactly(NUMBER);
        fixture.verifyErased(true);
    }

    /** GitLab can hide the issue, and nothing stored here rules that out. */
    @ParameterizedTest
    @CsvSource(nullValues = "none", textBlock = """
            none, Issue
            9, none
            9, Epic
            9, Requirement
            9, Of a new version
            """)
    void shouldEraseNothingWhenGitLabCanHideTheIssue(@Nullable Long author, @Nullable String type) {
        fixture.missing(author, type);
        fixture.answer(PROJECT, SHOWN);
        fixture.answer(ISSUE, ABSENT);

        var found = erase(false, true);

        assertThat(found.numbers()).isEmpty();
        assertThat(found.complete()).isTrue();
        fixture.verifyErased(false);
    }

    private record NoProof(String name, Answer issue, boolean complete, List<Answer> project) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<NoProof> noProofs() {
        return Stream.of(
                new NoProof(
                        "issue is there",
                        answer("{\"id\":\"gid://gitlab/Issue/%d\"}".formatted(ISSUE_NATIVE_ID), person("active")),
                        true,
                        List.of(SHOWN)),
                new NoProof(
                        "issue is hidden, but counted",
                        answer("null", counted(NATIVE_ID, 1), person("active")),
                        true,
                        List.of(SHOWN)),
                new NoProof(
                        "count is of another project",
                        answer("null", counted(NATIVE_ID + 1, 0), person("active")),
                        true,
                        List.of(SHOWN)),
                new NoProof(
                        "count is missing",
                        answer("null", "{\"id\":\"gid://gitlab/Project/4001\"}", person("active")),
                        true,
                        List.of(SHOWN)),
                new NoProof("project is missing", answer("null", "null", person("active")), true, List.of(SHOWN)),
                new NoProof("author is banned", absent("banned"), true, List.of(SHOWN)),
                new NoProof("state of the author is new", absent("hidden"), true, List.of(SHOWN)),
                new NoProof("author is gone", answer("null", "null"), true, List.of(SHOWN)),
                new NoProof("answer has an error", Answer.of(200, """
                                {"data":{"item":null,"project":{"id":"gid://gitlab/Project/4001","withNumber":{"count":0}},"author":{"state":"active"}},"errors":[{"message":"Timeout"}]}
                                """), false, List.of(SHOWN)),
                new NoProof("read is forbidden", Answer.of(403), false, List.of(SHOWN)),
                new NoProof("issues are off", ABSENT, true, List.of(project(NATIVE_ID, NAME, "disabled", 40, null))),
                new NoProof(
                        "role sees no confidential issue",
                        ABSENT,
                        true,
                        List.of(project(NATIVE_ID, NAME, "enabled", 10, 10))),
                new NoProof(
                        "project only public", ABSENT, true, List.of(project(NATIVE_ID, NAME, "enabled", null, null))),
                new NoProof("access is lost", ABSENT, true, List.of(REFUSED)),
                new NoProof("access is lost during the reads", ABSENT, true, List.of(SHOWN, REFUSED)),
                new NoProof(
                        "role is lost during the reads",
                        ABSENT,
                        true,
                        List.of(SHOWN, project(NATIVE_ID, NAME, "enabled", 10, null))),
                new NoProof(
                        "project has moved",
                        ABSENT,
                        true,
                        List.of(project(NATIVE_ID, "elsewhere/widgets", "enabled", 40, null))),
                new NoProof("limit", Answer.limited(), false, List.of(SHOWN)),
                new NoProof("limit after the issue", ABSENT, false, List.of(SHOWN, Answer.limited())),
                new NoProof("token is refused", Answer.of(401), false, List.of(SHOWN)),
                new NoProof("outage", Answer.of(503), false, List.of(SHOWN)),
                new NoProof("outage after the issue", ABSENT, false, List.of(SHOWN, Answer.of(503))));
    }

    @ParameterizedTest
    @MethodSource("noProofs")
    void shouldEraseNothingWhenTheAnswersCanHaveAnotherReason(NoProof answers) {
        fixture.answer(PROJECT, answers.project.toArray(Answer[]::new));
        fixture.answer(ISSUE, answers.issue);

        var found = erase(false, true);

        assertThat(found.numbers()).isEmpty();
        assertThat(found.complete()).isEqualTo(answers.complete);
        fixture.verifyErased(false);
    }

    static Stream<Arguments> tokensThatMayNotSeeTheIssue() {
        var fineGrained = Answer.of(200, "{\"scopes\":[\"granular\"],\"granular\":true}");
        return Stream.of(
                arguments(named("fine-grained", List.of(fineGrained)), true),
                arguments(named("fine-grained after the issue", List.of(API, fineGrained)), true),
                arguments(named("scopes are not named", List.of(Answer.of(200))), true),
                arguments(named("scopes are forbidden", List.of(Answer.of(403))), true),
                arguments(named("scopes are not found", List.of(REFUSED)), true),
                arguments(named("limit", List.of(Answer.limited())), false),
                arguments(named("outage", List.of(Answer.of(503))), false));
    }

    @ParameterizedTest
    @MethodSource("tokensThatMayNotSeeTheIssue")
    void shouldEraseNothingWithoutTheScopeThatShowsEveryIssue(List<Answer> token, boolean complete) {
        fixture.answer(PROJECT, SHOWN);
        fixture.answer(ISSUE, ABSENT);
        fixture.answer(TOKEN, token.toArray(Answer[]::new));

        var found = erase(false, true);

        assertThat(found.numbers()).isEmpty();
        assertThat(found.complete()).isEqualTo(complete);
        fixture.verifyErased(false);
    }

    @ParameterizedTest
    @CsvSource({"true, true", "false, false"})
    void shouldEraseNothingAfterACancelOrWithoutTheRepository(boolean cancelled, boolean mayWrite) {
        fixture.answer(PROJECT, SHOWN);
        fixture.answer(ISSUE, ABSENT);

        assertThat(erase(cancelled, mayWrite).numbers()).isEmpty();
        fixture.verifyErased(false);
    }

    /** Else a field that is renamed in the query would end every erasure without a sign. */
    @Test
    void shouldReadTheAnswerThatTheQueryAsksFor() {
        for (String field : List.of("item", "project", "author")) {
            Object answered = JsonPath.read(ABSENT.body(), "$.data." + field);
            assertVendorCouldReturn(GITLAB, "GetIssueExistence", field, answered);
        }
    }

    private ProvenDeletions erase(boolean cancelled, boolean mayWrite) {
        var repository = fixture.repository();
        var admission = mock(GitLabProjectAdmission.class);
        var read = GitLabAdmissionTestFixtures.permit(admission, WORKSPACE, repository, 3L);
        var links = mock(GitLabOrganizationLinkService.class);
        lenient().when(links.mayWriteRepository(eq(WORKSPACE), any())).thenReturn(mayWrite);
        var gitlab = GitLabCallsFixture.answeredBy(
                WORKSPACE,
                "https://gitlab.example",
                "token",
                request -> question(request).flatMap(fixture::answerTo));
        var properties = new GitLabSyncProperties(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO);
        return new GitLabDeletedIssues(gitlab, properties, fixture.deletedIssues(), admission, links)
                .erase(read, repository, Set.of(1), () -> cancelled);
    }

    /** The path of a REST read, or the IDs that a GraphQL read asks for. */
    private static Mono<String> question(ClientRequest request) {
        if (!request.url().getPath().equals("/api/graphql"))
            return Mono.just(request.url().getPath());
        var body = new MockClientHttpRequest(request.method(), request.url());
        return request.writeTo(body, ExchangeStrategies.withDefaults())
                .then(Mono.defer(body::getBodyAsString))
                .map(json -> Stream.of("item", "project", "number", "author")
                        .map(name -> JsonPath.<String>read(json, "$.variables." + name))
                        .collect(Collectors.joining(" ")));
    }

    /** The issue is not shown, and its author has the state. */
    private static Answer absent(String state) {
        return answer("null", person(state));
    }

    private static Answer answer(String issue, String author) {
        return answer(issue, counted(NATIVE_ID, 0), author);
    }

    private static Answer answer(String issue, String project, String author) {
        return Answer.of(
                200, "{\"data\":{\"item\":%s,\"project\":%s,\"author\":%s}}".formatted(issue, project, author));
    }

    private static String counted(long id, int count) {
        return "{\"id\":\"gid://gitlab/Project/%d\",\"withNumber\":{\"count\":%d}}".formatted(id, count);
    }

    private static String person(String state) {
        return "{\"state\":\"%s\"}".formatted(state);
    }

    private static Answer project(
            long id, String path, String issues, @Nullable Integer inProject, @Nullable Integer inGroup) {
        return Answer.of(200, """
                {"id":%d,"path_with_namespace":"%s","issues_access_level":"%s",
                 "permissions":{"project_access":%s,"group_access":%s}}
                """.formatted(id, path, issues, role(inProject), role(inGroup)));
    }

    private static String role(@Nullable Integer level) {
        return level == null ? "null" : "{\"access_level\":" + level + "}";
    }
}
