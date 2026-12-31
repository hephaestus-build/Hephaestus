package de.tum.cit.aet.hephaestus.reviews.review;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.adapter.RowSweepAdmission;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.adapter.ResultAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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

/** A page reads a running review again and again. Each read shows each reader only their own part. */
class ReviewLiveReadsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private WebTestClient http;

    @Autowired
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
    private ResultAccountAbsorptionContributor absorption;

    @Autowired
    private RowSweepAdmission admission;

    private Scenario scenario;
    private long ws;
    private long admin;
    private long first;
    private long second;
    private Review review;
    private long practiceOfFirst;
    private long practiceOfSecond;

    /** A running review of one item with two practices: one reviews the first person's part, one the second's. */
    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        ws = scenario.workspace().getId();
        admin = Objects.requireNonNull(scenario.account().getId());
        first = Objects.requireNonNull(data.member(ws).getId());
        second = Objects.requireNonNull(data.member(ws).getId());
        review = data.continuingReview(scenario, first, 0, 2, AboutRole.ASSIGNEE);
        practiceOfFirst = scenario.practice().getId();
        practiceOfSecond = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_id FROM review_practice WHERE review_id=? AND practice_id<>?",
                Long.class,
                review.getId(),
                practiceOfFirst));
        data.freeze(ws, review.getId(), second, AboutRole.ASSIGNEE);
    }

    @Test
    void shouldShowAPersonOnlyThePracticesOfTheirOwnWorkBeforeAnyResult() {
        var list = root() + "/my-reviews";
        refused(list + "?size=101", first, HttpStatus.BAD_REQUEST);
        refused(list + "?cursor=bad", first, HttpStatus.BAD_REQUEST);
        var rows = read(list, first).path("content");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).propertyNames())
                .containsExactlyInAnyOrder("reviewId", "itemId", "status", "reference", "createdAt");
        assertThat(rows.get(0).path("reference").propertyNames()).containsExactly("availability");
        assertThat(rows.get(0).path("reference").path("availability").asString())
                .isEqualTo("UNAVAILABLE");
        assertThat(rows.get(0).path("reviewId").asString())
                .isEqualTo(review.getId().toString());
        assertThat(read(list, admin).path("content")).isEmpty();
        refused(ownPath(), admin, HttpStatus.NOT_FOUND);
        var own = readLive(ownPath(), first);

        assertThat(slugs(own)).containsExactly(scenario.practice().getSlug());
        assertThat(own.path("status").asString()).isEqualTo("QUEUED");
        assertThat(own.path("practices").get(0).has("listed")).isFalse();
        assertThat(slugs(readLive(ownPath(), second))).hasSize(1).doesNotContainAnyElementsOf(slugs(own));
        var staff = readLive(staffPath(), admin);
        assertThat(slugs(staff)).hasSize(2);
        assertThat(staff.propertyNames()).containsExactlyInAnyOrder("status", "stopping", "practices");
        assertThat(staff.path("practices"))
                .as("no count and no person of a personal review")
                .allSatisfy(practice ->
                        assertThat(practice.propertyNames()).containsExactlyInAnyOrder("slug", "name", "status"));

        // Feedback mode Off gives the person nothing, so also no sign of a review that has no other practice for them.
        jdbc.update("UPDATE practice SET feedback_mode='OFF' WHERE id=?", practiceOfFirst);
        assertThat(read(list, first).path("content")).isEmpty();
        assertThat(read(list, second).path("content")).hasSize(1);
        refused(ownPath(), first, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldRemoveOnlyThePracticeThatWasTurnedOffAndTheReviewAfterTheLastOne() {
        data.freeze(ws, review.getId(), first, AboutRole.ASSIGNEE);
        jdbc.update("UPDATE practice SET feedback_mode='OFF' WHERE id=?", practiceOfSecond);
        assertThat(slugs(readLive(ownPath(), first)))
                .containsExactly(scenario.practice().getSlug());
        jdbc.update("UPDATE practice SET feedback_mode='OFF' WHERE id=?", practiceOfFirst);
        refused(ownPath(), first, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldGiveNoSignOfAnotherPersonsAiChoice() {
        var list = root() + "/my-reviews";
        var before = read(list, second);
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", first);
        jdbc.update(
                "UPDATE review_practice SET status='WITHHELD', reason='CONSENT_WITHHELD'"
                        + " WHERE review_id=? AND practice_id=?",
                review.getId(),
                practiceOfFirst);

        assertThat(read(list, second)).isEqualTo(before);
        assertThat(read(ownPath(), second).toString()).doesNotContain("CONSENT_WITHHELD", "NO_AI");
        var own = read(ownPath(), first);
        assertThat(own.path("live").path("practices").get(0).path("status").asString())
                .isEqualTo("WITHHELD");
        assertThat(own.path("results")).isEmpty();
    }

    /** One missing consent withholds every open practice of the review, also those about the other contributors. */
    @Test
    void shouldGiveOnlyAnAdminTheMissingConsentThatAnotherContributorCaused() {
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", first);
        withholdAll("CONSENT_WITHHELD");

        assertThat(reasons(readLive(ownPath(), second))).containsExactly("ROLE_UNAVAILABLE");
        assertThat(reasons(readLive(staffPath(), admin))).containsExactly("CONSENT_WITHHELD", "CONSENT_WITHHELD");

        withholdAll("met_on_incomplete_capture");
        assertThat(reasons(readLive(ownPath(), second))).containsExactly("RESULT_WITHHELD");
    }

    private void withholdAll(String reason) {
        jdbc.update("UPDATE review_practice SET status='WITHHELD', reason=? WHERE review_id=?", reason, review.getId());
    }

    private static List<String> reasons(JsonNode live) {
        return live.path("practices")
                .valueStream()
                .map(practice -> practice.path("reason").asString())
                .toList();
    }

    /** The one who asks for a review of another person's work learns what the review list tells them: its status. */
    @Test
    void shouldShowTheRequesterOfAnotherPersonsReviewOnlyItsStatus() {
        var requested =
                data.activeReview(data.onOtherWork(scenario), first, ReviewStatus.QUEUED, Instant.now(), second);
        jdbc.update(
                "UPDATE review SET cancel_requested=true, status='CANCELLED', stop_reason='CANCELLED',"
                        + " completed_at=now(), feedback_writing='WRITTEN' WHERE id=?",
                requested.getId());
        String path = ownPath(requested);

        assertThat(read(root() + "/my-reviews", second).toString())
                .doesNotContain(requested.getId().toString());
        var requester = readLive(path, second);

        assertThat(requester.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(requester.has("stopReason")).isFalse();
        assertThat(requester.has("feedbackWriting")).isFalse();
        assertThat(requester.path("practices")).isEmpty();
        var person = readLive(path, first);
        assertThat(person.path("practices")).hasSize(1);
        refused(path, Objects.requireNonNull(data.member(ws).getId()), HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldGiveEachPersonOnlyTheirOwnFeedbackOutcome() {
        var job = data.job(
                ws,
                new ReviewAssignmentId(
                        review.getId(), practiceOfFirst, scenario.item().getId()));
        var capture = json.createObjectNode();
        capture.putObject("feedbackOutcomes")
                .putObject(UUID.randomUUID().toString())
                .put("person", first)
                .put("place", "PAGE")
                .put("outcome", "FAILED");
        jdbc.update(
                "UPDATE review_job SET capture=CAST(? AS jsonb) WHERE workspace_id=? AND id=?",
                json.writeValueAsString(capture),
                ws,
                job);
        jdbc.update("UPDATE review SET feedback_writing='WRITTEN' WHERE workspace_id=? AND id=?", ws, review.getId());

        assertThat(readLive(ownPath(), first).path("feedbackWriting").asString())
                .isEqualTo("FAILED");
        assertThat(readLive(ownPath(), second).has("feedbackWriting")).isFalse();
        assertThat(readLive(staffPath(), admin).path("feedbackWriting").asString())
                .isEqualTo("WRITTEN");
    }

    /** The head of a review, its practices, its live state and the MCP tools follow one rule. */
    @ParameterizedTest(name = "items of an earlier release: {0}")
    @ValueSource(booleans = {true, false})
    void shouldShowAPracticeAsEndedWhileTheReviewStillRuns(boolean earlierRelease) {
        if (!earlierRelease) withoutJob();
        change(practiceOfFirst, "RUNNING");
        change(practiceOfSecond, "RUNNING");
        end(practiceOfFirst, "JUDGED", null);

        var personal = read(staffPath(), admin);
        assertThat(statuses(personal.path("practices"))).containsExactlyInAnyOrder("DONE", "RUNNING");
        assertThat(statuses(personal.path("live").path("practices"))).containsExactlyInAnyOrder("DONE", "RUNNING");
        assertThat(personal.path("progress").path("practicesEnded").asInt()).isOne();
        assertThat(personal.path("progress").path("practicesTotal").asInt()).isEqualTo(2);

        end(practiceOfSecond, "WITHHELD", "SOURCES_MOVED");
        saysBothEnded(read(staffPath(), admin));

        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(Membership.WorkspaceRole.ADMIN), null));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(admin))
                        .build()));
        try {
            var got = call("get_review", Map.of("reviewId", review.getId().toString()));
            assertThat(statuses(got.path("practices"))).containsExactlyInAnyOrder("DONE", "WITHHELD");
            var counts = call("list_reviews", Map.of()).path("reviews").get(0).path("practiceCounts");
            assertThat(counts.path("DONE").asInt()).isOne();
            assertThat(counts.path("WITHHELD").asInt()).isOne();
        } finally {
            WorkspaceContextHolder.clearContext();
            SecurityContextHolder.clearContext();
        }
    }

    /** One item stands for each person of a practice, and a run dates it when it closed the last one. */
    @Test
    void shouldEndAPracticeWithItsLastPersonAlsoWithoutAResult() {
        withoutJob();
        jdbc.update("UPDATE review SET status='RUNNING' WHERE id=?", review.getId());
        change(practiceOfFirst, "RUNNING");
        change(practiceOfSecond, "RUNNING");
        jdbc.update(
                "UPDATE review_item SET state='JUDGED' WHERE review_id=? AND practice_id=?",
                review.getId(),
                practiceOfFirst);
        jdbc.update(
                "UPDATE review_item SET attempted_at=now() WHERE review_id=? AND practice_id=?",
                review.getId(),
                practiceOfSecond);

        var detail = read(staffPath(), admin);
        assertThat(detail.path("progress").path("practicesEnded").asInt()).isOne();
        assertThat(detail.path("progress").path("practicesTotal").asInt()).isEqualTo(2);
        assertThat(detail.path("progress").path("stage").asString()).isEqualTo("CHECKING");
        assertThat(statuses(detail.path("practices"))).containsExactlyInAnyOrder("RUNNING", "WITHHELD");
    }

    /** The end of a review dates its open items, also when no run took them up. */
    @Test
    void shouldCountNoPracticeOfAReviewThatEndedBeforeItsStart() {
        withoutJob();
        end(practiceOfFirst, "WITHHELD", "CANCELLED");
        end(practiceOfSecond, "WITHHELD", "CANCELLED");
        jdbc.update(
                "UPDATE review SET checks=checks-'startedAt', cancel_requested=true, status='CANCELLED',"
                        + " stop_reason='CANCELLED', completed_at=now() WHERE id=?",
                review.getId());

        var progress = read(staffPath(), admin).path("progress");
        assertThat(progress.path("practicesEnded").asInt(-1)).isZero();
        assertThat(progress.path("practicesTotal").asInt(-1)).isZero();
        assertThat(progress.path("stage").asString()).isEqualTo("STOPPED");
    }

    private void withoutJob() {
        jdbc.update("UPDATE review_item SET job_id=NULL WHERE review_id=?", review.getId());
    }

    private void saysBothEnded(JsonNode detail) {
        assertThat(detail.path("progress").path("practicesEnded").asInt()).isEqualTo(2);
        assertThat(statuses(detail.path("practices"))).containsExactlyInAnyOrder("DONE", "WITHHELD");
        assertThat(statuses(detail.path("live").path("practices"))).containsExactlyInAnyOrder("DONE", "WITHHELD");
    }

    private static List<String> statuses(JsonNode practices) {
        return StreamSupport.stream(practices.spliterator(), false)
                .map(practice -> practice.path("status").asString())
                .toList();
    }

    /** What an attempt stores when it ends a practice, before the review ends. An item without a job gets its time. */
    private void end(long practice, String state, @Nullable String reason) {
        jdbc.update(
                "UPDATE review_item SET state=?, reason=?, attempted_at=CASE WHEN job_id IS NULL THEN now() END"
                        + " WHERE review_id=? AND practice_id=?",
                state,
                reason,
                review.getId(),
                practice);
    }

    /** The structured result of an MCP tool, called as the MCP endpoint calls it. */
    private JsonNode call(String name, Map<String, Object> arguments) {
        var result = tools.stream()
                .filter(tool -> tool.definition().name().equals(name))
                .findFirst()
                .orElseThrow()
                .call(arguments);
        assertThat(result.isError()).as("the tool's error").isNotEqualTo(true);
        return json.valueToTree(result.structuredContent());
    }

    /** The review can stop for a reason that comes from another person's practice. */
    @Test
    void shouldTellAPersonTheReasonOfTheirOwnPracticeAndNeverWhyTheReviewStopped() {
        change(practiceOfFirst, "DONE");
        jdbc.update(
                "UPDATE review_practice SET status='WITHHELD', reason='SOURCES_MOVED'"
                        + " WHERE review_id=? AND practice_id=?",
                review.getId(),
                practiceOfSecond);
        jdbc.update(
                "UPDATE review SET status='PARTIAL', stop_reason='SOURCES_MOVED', completed_at=now() WHERE id=?",
                review.getId());

        var read = readLive(ownPath(), first);
        assertThat(read.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(read.path("practices").get(0).path("status").asString()).isEqualTo("DONE");
        assertThat(read.toString()).doesNotContain("SOURCES_MOVED", "stopReason");
        var affected = readLive(ownPath(), second);
        assertThat(affected.has("stopReason")).isFalse();
        assertThat(affected.path("practices").get(0).path("reason").asString()).isEqualTo("SOURCES_MOVED");
        assertThat(readLive(staffPath(), admin).path("stopReason").asString()).isEqualTo("SOURCES_MOVED");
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
        assertThat(slugs(readLive(staffPath(), admin))).hasSize(2);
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
        assertThat(slugs(readLive(ownPath(), first))).hasSize(2);
        refused(ownPath(), second, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldNameTheCopiesOfEachReviewOfTheItemThatBeganBeforeTheReviewEnded() {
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
        var theirs = data.continuingReview(other, first, 0, 1);
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE id=?",
                other.practice().getId());
        // Check the query before the workspace's feedback modes can filter out a foreign practice.
        assertThat(reviewItems.practicesNamingPerson(ws, first)).containsExactly(practiceOfFirst);
        assertThat(read(root() + "/my-reviews", first).toString())
                .contains(review.getId().toString())
                .doesNotContain(theirs.getId().toString());
        String slug = other.workspace().getWorkspaceSlug();

        assertThat(get("/workspaces/" + slug + "/practices/reviews/" + review.getId(), theirAdmin))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/workspaces/" + slug + "/practices/reviews/" + theirs.getId(), admin))
                .isIn(HttpStatus.NOT_FOUND, HttpStatus.FORBIDDEN);
    }

    private void change(long practice, String status) {
        transactions.executeWithoutResult(tx -> assertThat(jdbc.update(
                        "UPDATE review_practice SET status=? WHERE review_id=? AND practice_id=?",
                        status,
                        review.getId(),
                        practice))
                .isOne());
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
        return root() + "/practices/items/" + of.getItemId() + "/own-trace?reviewId=" + of.getId();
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

    private static List<String> slugs(JsonNode live) {
        return StreamSupport.stream(live.path("practices").spliterator(), false)
                .map(practice -> practice.path("slug").asString())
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
