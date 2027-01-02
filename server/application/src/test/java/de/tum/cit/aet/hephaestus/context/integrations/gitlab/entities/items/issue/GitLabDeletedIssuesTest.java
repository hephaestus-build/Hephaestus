package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.DeletedIssuesFixture.AUTHOR_NATIVE_ID;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.DeletedIssuesFixture.ITEM_NATIVE_ID;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.DeletedIssuesFixture.NAME;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.DeletedIssuesFixture.NATIVE_ID;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.DeletedIssuesFixture.NUMBER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.DeletedIssuesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.DeletedIssuesFixture.Answer;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.ProvenDeletions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;

class GitLabDeletedIssuesTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final String PROJECT = "/api/v4/projects/" + NATIVE_ID;
    private static final String TOKEN = "/api/v4/personal_access_tokens/self";
    private static final Answer REFUSED = Answer.of(404);
    private static final Answer ABSENT = absent("active");

    private static final Answer API = Answer.of(200, "{\"scopes\":[\"api\",\"self_rotate\"]}");

    private static final long STORED_PROJECT = 7L;
    private static final long ISSUE = 20L;
    private static final long MERGE_REQUEST = 30L;

    /** Only its answers: the rows are GitLab's own. */
    private final DeletedIssuesFixture fixture = new DeletedIssuesFixture();

    @Mock
    private GitLabIssueRepository issues;

    @Mock
    private MergeRequestRepository mergeRequests;

    @Mock
    private GitLabDeletedItems deletedItems;

    @Mock
    private ApplicationEventPublisher events;

    @BeforeEach
    void storeBothItemsAndGiveTheTokenItsScope() {
        missing(AUTHOR_NATIVE_ID, "Issue", null);
        lenient().when(issues.existsById(ISSUE)).thenReturn(true);
        lenient().when(mergeRequests.existsById(MERGE_REQUEST)).thenReturn(true);
        fixture.answer(TOKEN, API);
    }

    /** The lists of GitLab name neither item. Issue 1 is on the list. */
    private void missing(@Nullable Long author, @Nullable String type, @Nullable Instant writtenAt) {
        lenient()
                .when(issues.findToProve(STORED_PROJECT))
                .thenReturn(List.of(
                        new StoredIssue(ISSUE - 1, ITEM_NATIVE_ID - 1, 1, AUTHOR_NATIVE_ID, "Issue", null),
                        new StoredIssue(ISSUE, ITEM_NATIVE_ID, NUMBER, author, type, writtenAt)));
        lenient()
                .when(mergeRequests.findToProve(STORED_PROJECT))
                .thenReturn(List.of(new StoredIssue(MERGE_REQUEST, ITEM_NATIVE_ID, NUMBER, author, null, writtenAt)));
    }

    private enum Item {
        ISSUE("issues", "Issue", 15),
        MERGE_REQUEST("merge_requests", "MergeRequest", 20);

        private final String name;
        private final String type;
        private final int lowestRole;

        Item(String name, String type, int lowestRole) {
            this.name = name;
            this.type = type;
            this.lowestRole = lowestRole;
        }

        private String globalId() {
            return "gid://gitlab/" + type + "/" + ITEM_NATIVE_ID;
        }

        private String question() {
            return globalId() + " " + NAME + " " + NUMBER + " gid://gitlab/User/" + AUTHOR_NATIVE_ID;
        }

        private Answer shown() {
            return project(this, NATIVE_ID, NAME, "enabled", lowestRole, null);
        }
    }

    /** Each role that sees every item of the project, given in the project or in its group. */
    @ParameterizedTest
    @CsvSource(nullValues = "none", textBlock = """
            ISSUE, enabled, 15, none
            ISSUE, enabled, 10, 20
            ISSUE, private, none, 50
            MERGE_REQUEST, enabled, 20, none
            MERGE_REQUEST, enabled, 15, 30
            MERGE_REQUEST, private, none, 50
            """)
    void shouldEraseAnItemThatIsAbsentForARoleThatSeesEveryItem(
            Item item, String feature, @Nullable Integer inProject, @Nullable Integer inGroup) {
        fixture.answer(PROJECT, project(item, NATIVE_ID, NAME, feature, inProject, inGroup));
        fixture.answer(item.question(), ABSENT);

        var found = erase(item, false, true);

        assertThat(found.numbers()).containsExactly(NUMBER);
        assertThat(found.complete()).isTrue();
        verifyErased(item, true);
    }

    /** A replica that is behind says of a new item that it does not exist. */
    @ParameterizedTest
    @CsvSource({"ISSUE, 599, false", "ISSUE, 600, true", "MERGE_REQUEST, 599, false", "MERGE_REQUEST, 600, true"})
    void shouldEraseAnAbsentItemOnlyWhenItsLastWriteIsTenMinutesOld(Item item, long seconds, boolean erased) {
        missing(AUTHOR_NATIVE_ID, "Issue", NOW.minusSeconds(seconds));
        fixture.answer(PROJECT, item.shown());
        fixture.answer(item.question(), ABSENT);

        assertThat(erase(item, false, true).numbers()).hasSize(erased ? 1 : 0);
        verifyErased(item, erased);
    }

    @ParameterizedTest
    @ValueSource(strings = {"blocked", "ldap_blocked", "blocked_pending_approval", "deactivated"})
    void shouldEraseAnAbsentItemOfAPersonWhoseWorkGitLabShows(String state) {
        fixture.answer(PROJECT, Item.MERGE_REQUEST.shown());
        fixture.answer(Item.MERGE_REQUEST.question(), absent(state));

        assertThat(erase(Item.MERGE_REQUEST, false, true).numbers()).containsExactly(NUMBER);
        verifyErased(Item.MERGE_REQUEST, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Issue", "Incident", "TASK"})
    void shouldEraseAnAbsentIssueOfATypeThatGitLabShows(String type) {
        missing(AUTHOR_NATIVE_ID, type, null);
        fixture.answer(PROJECT, Item.ISSUE.shown());
        fixture.answer(Item.ISSUE.question(), ABSENT);

        assertThat(erase(Item.ISSUE, false, true).numbers()).containsExactly(NUMBER);
        verifyErased(Item.ISSUE, true);
    }

    /** GitLab can hide the item, and nothing stored here rules that out. */
    @ParameterizedTest
    @CsvSource(nullValues = "none", textBlock = """
            ISSUE, none, Issue
            ISSUE, 9, none
            ISSUE, 9, Epic
            ISSUE, 9, Requirement
            ISSUE, 9, Of a new version
            MERGE_REQUEST, none, none
            """)
    void shouldEraseNothingWhenGitLabCanHideTheItem(Item item, @Nullable Long author, @Nullable String type) {
        missing(author, type, null);
        fixture.answer(PROJECT, item.shown());
        fixture.answer(item.question(), ABSENT);

        var found = erase(item, false, true);

        assertThat(found.numbers()).isEmpty();
        assertThat(found.complete()).isTrue();
        verifyErased(item, false);
    }

    private record NoProof(Item item, String name, Answer answer, boolean complete, List<Answer> project) {
        @Override
        public String toString() {
            return item + ": " + name;
        }
    }

    static Stream<NoProof> noProofs() {
        return Stream.of(Item.values()).flatMap(GitLabDeletedIssuesTest::noProofs);
    }

    private static Stream<NoProof> noProofs(Item item) {
        var shown = item.shown();
        int tooLow = item.lowestRole - 5;
        return Stream.of(
                new NoProof(
                        item,
                        "item is there",
                        answer("{\"id\":\"%s\"}".formatted(item.globalId()), person("active")),
                        true,
                        List.of(shown)),
                new NoProof(
                        item,
                        "item is hidden, but counted",
                        answer("null", counted(NATIVE_ID, 1), person("active")),
                        true,
                        List.of(shown)),
                new NoProof(
                        item,
                        "count is of another project",
                        answer("null", counted(NATIVE_ID + 1, 0), person("active")),
                        true,
                        List.of(shown)),
                new NoProof(
                        item,
                        "count is missing",
                        answer("null", "{\"id\":\"gid://gitlab/Project/4001\"}", person("active")),
                        true,
                        List.of(shown)),
                new NoProof(item, "project is missing", answer("null", "null", person("active")), true, List.of(shown)),
                new NoProof(item, "author is banned", absent("banned"), true, List.of(shown)),
                new NoProof(item, "state of the author is new", absent("hidden"), true, List.of(shown)),
                new NoProof(item, "author is gone", answer("null", "null"), true, List.of(shown)),
                new NoProof(item, "answer has an error", Answer.of(200, """
                                {"data":{"item":null,"project":{"id":"gid://gitlab/Project/4001","withNumber":{"count":0}},"author":{"state":"active"}},"errors":[{"message":"Timeout"}]}
                                """), false, List.of(shown)),
                new NoProof(item, "read is forbidden", Answer.of(403), false, List.of(shown)),
                new NoProof(
                        item,
                        "feature is off",
                        ABSENT,
                        true,
                        List.of(project(item, NATIVE_ID, NAME, "disabled", 40, null))),
                new NoProof(
                        item,
                        "role does not see every item",
                        ABSENT,
                        true,
                        List.of(project(item, NATIVE_ID, NAME, "enabled", tooLow, 10))),
                new NoProof(
                        item,
                        "project only public",
                        ABSENT,
                        true,
                        List.of(project(item, NATIVE_ID, NAME, "enabled", null, null))),
                new NoProof(item, "access is lost", ABSENT, true, List.of(REFUSED)),
                new NoProof(item, "access is lost during the reads", ABSENT, true, List.of(shown, REFUSED)),
                new NoProof(
                        item,
                        "role is lost during the reads",
                        ABSENT,
                        true,
                        List.of(shown, project(item, NATIVE_ID, NAME, "enabled", tooLow, null))),
                new NoProof(
                        item,
                        "project has moved",
                        ABSENT,
                        true,
                        List.of(project(item, NATIVE_ID, "elsewhere/widgets", "enabled", 40, null))),
                new NoProof(item, "limit", Answer.limited(), false, List.of(shown)),
                new NoProof(item, "limit after the item", ABSENT, false, List.of(shown, Answer.limited())),
                new NoProof(item, "token is refused", Answer.of(401), false, List.of(shown)),
                new NoProof(item, "outage", Answer.of(503), false, List.of(shown)),
                new NoProof(item, "outage after the item", ABSENT, false, List.of(shown, Answer.of(503))));
    }

    @ParameterizedTest
    @MethodSource("noProofs")
    void shouldEraseNothingWhenTheAnswersCanHaveAnotherReason(NoProof answers) {
        var item = answers.item;
        fixture.answer(PROJECT, answers.project.toArray(Answer[]::new));
        fixture.answer(item.question(), answers.answer);

        var found = erase(item, false, true);

        assertThat(found.numbers()).isEmpty();
        assertThat(found.complete()).isEqualTo(answers.complete);
        verifyErased(item, false);
    }

    static Stream<Arguments> tokensThatMayNotSeeTheItem() {
        var fineGrained = Answer.of(200, "{\"scopes\":[\"granular\"],\"granular\":true}");
        return Stream.of(Item.values())
                .flatMap(item -> Stream.of(
                        arguments(item, named("fine-grained", List.of(fineGrained)), true),
                        arguments(item, named("fine-grained after the item", List.of(API, fineGrained)), true),
                        arguments(item, named("scopes are not named", List.of(Answer.of(200))), true),
                        arguments(item, named("scopes are forbidden", List.of(Answer.of(403))), true),
                        arguments(item, named("scopes are not found", List.of(REFUSED)), true),
                        arguments(item, named("limit", List.of(Answer.limited())), false),
                        arguments(item, named("outage", List.of(Answer.of(503))), false)));
    }

    @ParameterizedTest
    @MethodSource("tokensThatMayNotSeeTheItem")
    void shouldEraseNothingWithoutTheScopeThatShowsEveryItem(Item item, List<Answer> token, boolean complete) {
        fixture.answer(PROJECT, item.shown());
        fixture.answer(item.question(), ABSENT);
        fixture.answer(TOKEN, token.toArray(Answer[]::new));

        var found = erase(item, false, true);

        assertThat(found.numbers()).isEmpty();
        assertThat(found.complete()).isEqualTo(complete);
        verifyErased(item, false);
    }

    @ParameterizedTest
    @CsvSource({"ISSUE, true, true", "ISSUE, false, false", "MERGE_REQUEST, true, true", "MERGE_REQUEST, false, false"})
    void shouldEraseNothingAfterACancelOrWithoutTheRepository(Item item, boolean cancelled, boolean mayWrite) {
        fixture.answer(PROJECT, item.shown());
        fixture.answer(item.question(), ABSENT);

        assertThat(erase(item, cancelled, mayWrite).numbers()).isEmpty();
        verifyErased(item, false);
    }

    /** Else a field that is renamed in the query would end every erasure without a sign. */
    @ParameterizedTest
    @EnumSource
    void shouldReadTheAnswerThatTheQueryAsksFor(Item item) {
        for (String field : List.of("item", "project", "author")) {
            Object answered = JsonPath.read(ABSENT.body(), "$.data." + field);
            assertVendorCouldReturn(GITLAB, "Get" + item.type + "Existence", field, answered);
        }
    }

    private void verifyErased(Item item, boolean erased) {
        boolean issue = item == Item.ISSUE;
        verify(deletedItems, erased ? times(1) : never())
                .add(
                        STORED_PROJECT,
                        issue ? GitLabDeletedItem.Kind.ISSUE : GitLabDeletedItem.Kind.MERGE_REQUEST,
                        List.of(ITEM_NATIVE_ID));
        verify(issues, erased && issue ? times(1) : never()).deleteById(any());
        verify(mergeRequests, erased && !issue ? times(1) : never()).deleteById(any());
        if (!erased) {
            verifyNoInteractions(events);
        } else if (issue) {
            verify(issues).deleteById(ISSUE);
            verify(events).publishEvent(any(ScmDomainEvent.IssueDeleted.class));
        } else {
            verify(mergeRequests).deleteById(MERGE_REQUEST);
            verify(events).publishEvent(any(ScmDomainEvent.PullRequestDeleted.class));
        }
    }

    private ProvenDeletions erase(Item item, boolean cancelled, boolean mayWrite) {
        var project = new Project();
        project.setId(STORED_PROJECT);
        project.setServerId(3L);
        project.setNativeId(NATIVE_ID);
        project.setPathWithNamespace(NAME);
        var admission = mock(GitLabProjectAdmission.class);
        var read = GitLabAdmissionTestFixtures.permit(admission, WORKSPACE, project, 3L);
        var writeAccess = mock(GitLabProjectWriteAccess.class);
        lenient().when(writeAccess.mayWrite(eq(WORKSPACE), any())).thenReturn(mayWrite);
        var credentials = new ConnectedWorkspaces();
        credentials.connect(
                WORKSPACE,
                ActiveConnectionFixtures.gitLab(read.connection().connectionId(), 41L, "https://gitlab.example"),
                "token");
        var gitlab = GitLabCallsFixture.answeredBy(
                credentials, request -> question(request).flatMap(fixture::answerTo));
        var properties = new GitLabSyncProperties(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO);
        var deleted = new GitLabDeletedIssues(
                gitlab,
                properties,
                issues,
                mergeRequests,
                deletedItems,
                events,
                admission,
                writeAccess,
                Clock.fixed(NOW, ZoneOffset.UTC));
        return switch (item) {
            case ISSUE -> deleted.eraseIssues(read, project, Set.of(1), () -> cancelled);
            case MERGE_REQUEST -> deleted.eraseMergeRequests(read, project, Set.of(1), () -> cancelled);
        };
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

    /** The item is not shown, and its author has the state. */
    private static Answer absent(String state) {
        return answer("null", person(state));
    }

    private static Answer answer(String item, String author) {
        return answer(item, counted(NATIVE_ID, 0), author);
    }

    private static Answer answer(String item, String project, String author) {
        return Answer.of(200, "{\"data\":{\"item\":%s,\"project\":%s,\"author\":%s}}".formatted(item, project, author));
    }

    private static String counted(long id, int count) {
        return "{\"id\":\"gid://gitlab/Project/%d\",\"withNumber\":{\"count\":%d}}".formatted(id, count);
    }

    private static String person(String state) {
        return "{\"state\":\"%s\"}".formatted(state);
    }

    private static Answer project(
            Item item, long id, String path, String feature, @Nullable Integer inProject, @Nullable Integer inGroup) {
        return Answer.of(200, """
                {"id":%d,"path_with_namespace":"%s","%s_access_level":"%s",
                 "permissions":{"project_access":%s,"group_access":%s}}
                """.formatted(id, path, item.name, feature, role(inProject), role(inGroup)));
    }

    private static String role(@Nullable Integer level) {
        return level == null ? "null" : "{\"access_level\":" + level + "}";
    }
}
