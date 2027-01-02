package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.RowSweepAdmission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.CheckAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.McpToolCalls;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A page reads a running review again and again. A person of the review reads all of its Workflows. */
class ReviewLiveReadsIntegrationTest extends BaseIntegrationTest {
    private static final String OTHER = "other-work";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private List<McpTool> tools;

    @Autowired
    private CheckAccountAbsorptionContributor absorption;

    @Autowired
    private RowSweepAdmission admission;

    private Scenario scenario;
    private long ws;
    private long admin;
    private long first;
    private long second;
    private Review review;

    /** A running review of one item with two Workflows. The first person wrote the work, the second is assigned. */
    @BeforeEach
    void setUp(@Autowired MonitoredPullRequestData monitored) {
        scenario = monitored.of(data.scenario());
        ws = scenario.workspace().getId();
        openToMembers();
        admin = Objects.requireNonNull(scenario.account().getId());
        first = Objects.requireNonNull(data.member(ws).getId());
        second = Objects.requireNonNull(data.member(ws).getId());
        review = data.activeReview(scenario, first, ReviewStatus.RUNNING, Instant.now(), null);
        data.ask(review, OTHER);
        data.freeze(ws, review.getId(), second, AboutRole.ASSIGNEE);
    }

    @Test
    void shouldShowTheWorkflowsOfARunningReviewToItsPeopleAndToNoOtherMember() {
        var list = root() + "/my-reviews";
        refused(list + "?size=101", first, HttpStatus.BAD_REQUEST);
        refused(list + "?cursor=bad", first, HttpStatus.BAD_REQUEST);
        var rows = read(list, first).path("content");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).propertyNames())
                .containsExactlyInAnyOrder("reviewId", "itemId", "status", "reference", "createdAt");
        assertThat(rows.get(0).path("reference").path("availability").asString())
                .isEqualTo("AVAILABLE");
        assertThat(rows.get(0).path("reviewId").asString())
                .isEqualTo(review.getId().toString());
        assertThat(read(list, admin).path("content")).isEmpty();
        refused(ownPath(), admin, HttpStatus.NOT_FOUND);

        for (long person : List.of(first, second)) {
            var own = readLive(ownPath(), person);
            assertThat(own.path("status").asString()).isEqualTo("RUNNING");
            assertThat(states(own)).containsExactly(OTHER + " OPEN", ReviewIntegrationData.WORKFLOW + " OPEN");
        }
        var staff = readLive(staffPath(), admin);
        assertThat(states(staff)).hasSize(2);
        assertThat(staff.propertyNames()).containsExactlyInAnyOrder("status", "stopping", "workflows", "practices");
        assertThat(staff.path("practices")).as("only a test has practices").isEmpty();
        assertThat(staff.path("workflows"))
                .as("no person")
                .allSatisfy(workflow ->
                        assertThat(workflow.propertyNames()).containsExactlyInAnyOrder("key", "name", "state"));
    }

    private void openToMembers() {
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='WORKSPACE',proof_state='PROVEN',
                    proof_reason='PUBLIC_ON_PROVIDER',repository_visibility_confirmed_at=statement_timestamp(),
                    public_observation_at=statement_timestamp(),%s WHERE workspace_id=?
                """.formatted(WITH_CURRENT_ACCESS), ws)).isPositive();
    }

    private void closeToMembers() {
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,public_observation_at=NULL
                WHERE workspace_id=?
                """, ws)).isPositive();
    }

    private List<String> privatePaths(Review of) {
        return List.of(ownPath(of), root() + "/evaluation/traces/mine/" + of.getId());
    }

    @ParameterizedTest
    @EnumSource(ReviewStatus.class)
    void shouldGiveTheAuthorTheStoredStateInTheListAndBothPrivateTraces(ReviewStatus status) {
        var request = data.requestedReview(scenario, status, first);
        data.freeze(ws, request.getId(), first, AboutRole.AUTHOR);
        var entries = read(root() + "/my-reviews", first).path("content");
        assertThat(entries.valueStream()
                        .filter(row -> row.path("reviewId")
                                .asString()
                                .equals(request.getId().toString())))
                .singleElement()
                .satisfies(row -> assertThat(row.path("status").asString()).isEqualTo(status.name()));
        for (String path : privatePaths(request)) {
            var trace = read(path, first);
            assertThat(trace.path("review").path("status").asString()).isEqualTo(status.name());
            assertThat(trace.path("live").path("status").asString()).isEqualTo(status.name());
        }
    }

    @Test
    void shouldHideAndRestoreAnInFlightReviewWithAccessToTheWork() {
        String list = root() + "/my-reviews";
        assertThat(read(list, first).path("content")).hasSize(1);
        for (String path : privatePaths(review))
            assertThat(readLive(path, first).path("status").asString()).isEqualTo("RUNNING");
        closeToMembers();
        assertThat(read(list, first).path("content")).isEmpty();
        for (String path : privatePaths(review)) refused(path, first, HttpStatus.NOT_FOUND);
        openToMembers();
        assertThat(read(list, first).path("content")).hasSize(1);
        for (String path : privatePaths(review))
            assertThat(readLive(path, first).path("status").asString()).isEqualTo("RUNNING");
    }

    @Test
    void shouldKeepFinishedReviewsWithoutTheWorkAndSkipHiddenRowsBeforeTheCursor() {
        var older = data.requestedReview(scenario, ReviewStatus.COMPLETE, second);
        data.freeze(ws, older.getId(), first, AboutRole.AUTHOR);
        jdbc.update(
                "UPDATE review SET created_at=? WHERE workspace_id=? AND id=?",
                Timestamp.from(review.getCreatedAt().minusSeconds(10)),
                ws,
                older.getId());
        closeToMembers();
        var page = read(root() + "/my-reviews?size=1", first);
        assertThat(page.path("content")).hasSize(1);
        assertThat(page.path("content").path(0).path("reviewId").asString())
                .isEqualTo(older.getId().toString());
        assertThat(page.path("content")
                        .path(0)
                        .path("reference")
                        .path("availability")
                        .asString())
                .isEqualTo("UNAVAILABLE");
        assertThat(page.path("nextCursor").isNull() || page.path("nextCursor").isMissingNode())
                .isTrue();
        for (String path : privatePaths(older)) {
            var trace = read(path, first);
            assertThat(trace.path("item").path("reference").path("availability").asString())
                    .isEqualTo("UNAVAILABLE");
            assertThat(trace.path("review").path("status").asString()).isEqualTo("COMPLETE");
            assertThat(trace.path("events")).isEmpty();
            assertThat(trace.path("runs")).isEmpty();
        }
    }

    @Test
    void shouldKeepOnlyTheRequestersReceiptWhenTheWorkCloses() {
        var requested = data.requestedReview(scenario, ReviewStatus.RUNNING, first);
        data.freeze(ws, requested.getId(), first, AboutRole.AUTHOR);
        data.ask(requested, OTHER);
        closeToMembers();
        var rows = read(root() + "/my-reviews", first).path("content");
        assertThat(rows).hasSize(1);
        assertThat(rows.path(0).path("reviewId").asString())
                .isEqualTo(requested.getId().toString());
        assertThat(rows.path(0).path("reference").path("availability").asString())
                .isEqualTo("UNAVAILABLE");
        for (String path : privatePaths(requested)) {
            var trace = read(path, first);
            assertThat(trace.path("review").path("status").asString()).isEqualTo("RUNNING");
            assertThat(trace.path("review").path("createdAt").isString()).isTrue();
            assertThat(trace.path("live").isNull()).isTrue();
            assertThat(trace.path("events")).isEmpty();
            assertThat(trace.path("runs")).isEmpty();
            assertThat(trace.path("outcomes")).isEmpty();
            assertThat(trace.toString()).doesNotContain(OTHER, "title", "url", "question");
            refused(path, second, HttpStatus.NOT_FOUND);
            refused(path, admin, HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void shouldRefuseAnEmptyRequestAndAnUnrelatedEventEvenToAnAdmin() {
        var requested = data.requestedReview(scenario, ReviewStatus.QUEUED, first);
        long someone = Objects.requireNonNull(data.member(ws).getId());
        for (long reader : List.of(someone, admin)) {
            for (String path : privatePaths(requested)) refused(path, reader, HttpStatus.NOT_FOUND);
            for (String path : privatePaths(review)) refused(path, reader, HttpStatus.NOT_FOUND);
            assertThat(read(root() + "/my-reviews", reader).path("content")).isEmpty();
        }
    }

    @Test
    void shouldGiveTheTrueReasonOnlyToAnAdminWhoCanOpenTheWork() {
        var list = root() + "/my-reviews";
        var before = read(list, second);
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", first);
        end(OTHER, "WITHHELD", "CONSENT_WITHHELD");
        end(ReviewIntegrationData.WORKFLOW, "WITHHELD", "AI_NOT_ALLOWED");

        assertThat(read(list, second)).isEqualTo(before);
        var login = jdbc.queryForObject("SELECT display_name FROM account WHERE id=?", String.class, first);
        assertThat(read(ownPath(), second).toString()).doesNotContain("NO_AI", "AI_NOT_ALLOWED", login);
        assertThat(reasons(readLive(ownPath(), second))).containsExactly("NOT_REVIEWED", "NOT_REVIEWED");
        var opened = read(staffPath(), admin);
        assertThat(reasons(opened)).containsExactly("CONSENT_WITHHELD", "AI_NOT_ALLOWED");
        assertThat(reasons(opened.path("live"))).containsExactly("CONSENT_WITHHELD", "AI_NOT_ALLOWED");
        assertThat(opened.toString()).doesNotContain(login);

        end(OTHER, "WITHHELD", "ROLE_UNAVAILABLE");
        assertThat(reasons(readLive(ownPath(), second))).containsExactly("NOT_REVIEWED", "NOT_REVIEWED");
        closeToMembers();
        var closed = read(staffPath(), admin);
        assertThat(closed.path("status").asString()).isEqualTo("RUNNING");
        assertThat(reasons(closed)).containsExactly("NOT_REVIEWED", "NOT_REVIEWED");
        assertThat(closed.toString()).doesNotContain("AI_NOT_ALLOWED", "ROLE_UNAVAILABLE");
    }

    private static List<String> reasons(JsonNode live) {
        return live.path("workflows")
                .valueStream()
                .map(workflow -> workflow.path("reason").asString())
                .toList();
    }

    /** The one who asks for a review of another person's work learns what the review list tells them: its status. */
    @Test
    void shouldShowTheRequesterOfAnotherPersonsReviewOnlyItsStatus() {
        var requested =
                data.activeReview(data.onOtherWork(scenario), first, ReviewStatus.QUEUED, Instant.now(), second);
        jdbc.update(
                "UPDATE review SET cancel_requested=true, status='CANCELLED', stop_reason='CANCELLED',"
                        + " completed_at=now() WHERE id=?",
                requested.getId());
        String path = ownPath(requested);

        assertThat(read(root() + "/my-reviews", second).toString())
                .doesNotContain(requested.getId().toString());
        var requester = readLive(path, second);

        assertThat(requester.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(requester.has("stopReason")).isFalse();
        assertThat(requester.path("workflows")).isEmpty();
        var person = readLive(path, first);
        assertThat(person.path("workflows")).hasSize(1);
        refused(path, Objects.requireNonNull(data.member(ws).getId()), HttpStatus.NOT_FOUND);
    }

    /** The head of a review, its live state and the MCP tools follow one rule. */
    @Test
    void shouldShowAWorkflowAsEndedWhileTheReviewStillRuns() {
        end(OTHER, "ANSWERED", null);

        var detail = read(staffPath(), admin);
        assertThat(states(detail.path("live")))
                .containsExactly(OTHER + " ANSWERED", ReviewIntegrationData.WORKFLOW + " OPEN");
        assertThat(detail.path("progress").path("practicesEnded").asInt()).isOne();
        assertThat(detail.path("progress").path("practicesTotal").asInt()).isEqualTo(2);

        end(ReviewIntegrationData.WORKFLOW, "WITHHELD", "SOURCES_MOVED");
        assertThat(read(staffPath(), admin)
                        .path("progress")
                        .path("practicesEnded")
                        .asInt())
                .isEqualTo(2);

        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(Membership.WorkspaceRole.ADMIN), null));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(admin))
                        .build()));
        try {
            var got = call("get_review", Map.of("reviewId", review.getId().toString()));
            assertThat(states(got.path("live")))
                    .containsExactly(OTHER + " ANSWERED", ReviewIntegrationData.WORKFLOW + " WITHHELD");
            var counts = call("list_reviews", Map.of()).path("reviews").get(0).path("workflowCounts");
            assertThat(counts.path("ANSWERED").asInt()).isOne();
            assertThat(counts.path("WITHHELD").asInt()).isOne();
        } finally {
            WorkspaceContextHolder.clearContext();
            SecurityContextHolder.clearContext();
        }
    }

    /** What a run stores when it ends a Workflow, before the review ends. */
    private void end(String workflow, String state, @Nullable String reason) {
        assertThat(jdbc.update(
                        "UPDATE reviews.review_workflow SET state=?, reason=? WHERE review_id=? AND workflow_key=?",
                        state,
                        reason,
                        review.getId(),
                        workflow))
                .isOne();
    }

    /** The structured result of an MCP tool, called as the MCP endpoint calls it. */
    private JsonNode call(String name, Map<String, Object> arguments) {
        return json.valueToTree(McpToolCalls.call(tools, name, arguments));
    }

    /** The review can stop for a reason that is about somebody else. */
    @Test
    void shouldTellAPersonHowEachWorkflowEndedAndNeverWhyTheReviewStopped() {
        end(OTHER, "ANSWERED", null);
        end(ReviewIntegrationData.WORKFLOW, "WITHHELD", "SOURCES_MOVED");
        jdbc.update(
                "UPDATE review SET status='PARTIAL', stop_reason='AUTHORITY_CHANGED', completed_at=now() WHERE id=?",
                review.getId());

        var own = readLive(ownPath(), first);
        assertThat(own.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(states(own)).containsExactly(OTHER + " ANSWERED", ReviewIntegrationData.WORKFLOW + " WITHHELD");
        assertThat(own.path("workflows").get(1).path("reason").asString()).isEqualTo("SOURCES_MOVED");
        assertThat(own.has("stopReason")).isFalse();
        assertThat(readLive(staffPath(), admin).path("stopReason").asString()).isEqualTo("AUTHORITY_CHANGED");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE membership SET left_at=now() WHERE account_id=?",
                "UPDATE account SET status='BLOCKED' WHERE id=?"
            })
    void shouldRefuseTheListToAPersonWhoLeftOrWasBlocked(String loss) {
        jdbc.update(loss, first);
        assertThat(get(root() + "/my-reviews", first))
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldRefuseTheOwnReadToAPersonWhoLeftAndKeepTheOthers() {
        readLive(ownPath(), first);
        jdbc.update("UPDATE membership SET left_at=now() WHERE account_id=?", first);
        assertThat(get(ownPath(), first)).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(states(readLive(staffPath(), admin))).hasSize(2);
    }

    @Test
    void shouldRefuseTheStaffReadToAnAdminWhoBecameAMember() {
        readLive(staffPath(), admin);
        jdbc.update("UPDATE membership SET role='MEMBER' WHERE workspace_id=? AND account_id=?", ws, admin);
        refused(staffPath(), admin, HttpStatus.FORBIDDEN);
    }

    /** Two accounts of one person become one. */
    @Test
    void shouldFollowTheNewAssignmentOfBothAccounts() {
        transactions.executeWithoutResult(tx -> {
            admission.admitAccountAbsorption(verifiedClaim(first, second, new PersonIdentity(1, "second", null)));
            absorption.absorb(first, second);
        });
        assertThat(states(readLive(ownPath(), first))).hasSize(2);
        refused(ownPath(), second, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldNameTheCopiesOfEachReviewOfTheItemThatBeganBeforeTheReviewEnded() {
        end(OTHER, "ANSWERED", null);
        var idle = data.requestedReview(scenario, ReviewStatus.CANCELLED, admin).getId();
        var ended =
                data.requestedReview(scenario, ReviewStatus.CANCELLED, admin).getId();
        var last = data.requestedReview(scenario, ReviewStatus.CANCELLED, admin).getId();
        jdbc.update(
                "UPDATE review SET checks=checks||jsonb_build_object('startedAt',now()) WHERE workspace_id=? AND id IN (?,?)",
                ws,
                ended,
                last);
        // None of them has a copy, so each row is a review that proves nothing.
        assertThat(reviews.readCopies(ws, Set.of(idle))).hasSize(2).allSatisfy(row -> {
            assertThat(row.getReviewId()).isEqualTo(idle);
            assertThat(row.getItemId()).isEqualTo(scenario.item().getId());
            assertThat(row.getCopyId()).isNull();
        });
        assertThat(reviews.readCopies(ws, Set.of(ended))).hasSize(2);
        assertThat(reviews.readCopies(ws, Set.of(last))).hasSize(3);
        assertThat(reviews.readCopies(data.scenario().workspace().getId(), Set.of(last)))
                .isEmpty();
    }

    @Test
    void shouldKeepTheReviewsOfTwoWorkspacesApart() {
        var other = data.inAnotherWorkspace(scenario);
        long theirAdmin = Objects.requireNonNull(other.account().getId());
        var theirs = data.activeReview(other, first, ReviewStatus.RUNNING, Instant.now(), null);
        assertThat(read(root() + "/my-reviews", first).toString())
                .contains(review.getId().toString())
                .doesNotContain(theirs.getId().toString());
        String slug = other.workspace().getWorkspaceSlug();

        assertThat(get("/workspaces/" + slug + "/practices/reviews/" + review.getId(), theirAdmin))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/workspaces/" + slug + "/practices/reviews/" + theirs.getId(), admin))
                .isIn(HttpStatus.NOT_FOUND, HttpStatus.FORBIDDEN);
    }

    private String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    private String staffPath() {
        return root() + "/practices/reviews/" + review.getId();
    }

    private String ownPath() {
        return ownPath(review);
    }

    private String ownPath(Review of) {
        return root() + "/evaluation/traces/items/" + of.getItemId() + "/mine?reviewId=" + of.getId();
    }

    private JsonNode readLive(String path, long account) {
        return read(path, account).path("live");
    }

    private JsonNode read(String path, long account) {
        String body = Objects.requireNonNull(http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
        return json.readTree(body);
    }

    /** The key and the state of each Workflow. */
    private static List<String> states(JsonNode live) {
        return live.path("workflows")
                .valueStream()
                .map(workflow -> workflow.path("key").asString() + " "
                        + workflow.path("state").asString())
                .toList();
    }

    private void refused(String path, long account, HttpStatus status) {
        assertThat(get(path, account)).as(path).isEqualTo(status);
    }

    private HttpStatus get(String path, long account) {
        return HttpStatus.valueOf(http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value());
    }
}
