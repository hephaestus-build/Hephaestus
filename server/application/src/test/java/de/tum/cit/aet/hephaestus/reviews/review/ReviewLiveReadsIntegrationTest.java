package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.reviews.adapter.ResultAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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
    private JdbcClient client;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private List<McpTool> tools;

    @Autowired
    private ResultAccountAbsorptionContributor absorption;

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
        review = data.continuingReview(scenario, first, 0, 2);
        practiceOfFirst = scenario.practice().getId();
        practiceOfSecond = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_id FROM review_practice WHERE review_id=? AND practice_id<>?",
                Long.class,
                review.getId(),
                practiceOfFirst));
        jdbc.update(
                "UPDATE review_item SET detail=jsonb_build_object('developerId',?::bigint)"
                        + " WHERE review_id=? AND practice_id=?",
                second,
                review.getId(),
                practiceOfSecond);
    }

    @Test
    void reviewAddressReturnsOnlyTheNamedPersonsPractices() {
        String path = root() + "/my-reviews/" + review.getId();
        assertThat(read(path, first)).isEqualTo(read(ownPath(), first));
        assertThat(read(path, second)).isEqualTo(read(ownPath(), second));
        refused(path, admin, HttpStatus.NOT_FOUND);
        var staff = read(staffPath() + "/trace", admin);
        assertThat(staff.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(staff.path("content").isNull()).isTrue();
        refused(staffPath(), first, HttpStatus.FORBIDDEN);
        var foreign = data.inAnotherWorkspace(scenario);
        var foreignAdmin = Objects.requireNonNull(foreign.account().getId());
        refused(
                "/workspaces/" + foreign.workspace().getWorkspaceSlug() + "/my-reviews/" + review.getId(),
                foreignAdmin,
                HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldShowAPersonOnlyThePracticesOfTheirOwnWorkBeforeAnyResult() {
        var list = root() + "/my-reviews";
        refused(list + "?size=101", first, HttpStatus.BAD_REQUEST);
        refused(list + "?cursor=bad", first, HttpStatus.BAD_REQUEST);
        var rows = read(list, first).path("content");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).propertyNames())
                .containsExactlyInAnyOrder("reviewId", "itemId", "status", "label", "createdAt");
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
        jdbc.update(
                "UPDATE review_item SET detail=jsonb_build_object('developerId',?::bigint) WHERE review_id=?",
                first,
                review.getId());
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
        assertThat(requester.path("practices")).isEmpty();
        var person = readLive(path, first);
        assertThat(person.path("practices")).hasSize(1);
        refused(path, Objects.requireNonNull(data.member(ws).getId()), HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldGiveATeamReviewsPracticesToTheTeamAndOnlyItsStatusToOtherStaff() {
        var rows = new TeamReviewRows(client);
        rows.teamMentoring(ws, true);
        var team = rows.team(ws, first);
        rows.readBy(review.getId(), team);

        assertThat(read(root() + "/my-reviews", first).path("content")).isEmpty();
        refused(ownPath(), first, HttpStatus.NOT_FOUND);
        jdbc.update(
                "UPDATE review_practice SET status='WITHHELD', reason='SOURCES_MOVED' WHERE review_id=? AND practice_id=?",
                review.getId(),
                practiceOfSecond);
        refused(
                root() + "/team-projects/" + team + "/reviews/" + review.getId() + "/coverage",
                first,
                HttpStatus.NOT_FOUND);
        assertThat(jdbc.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,total_calls,pricing_state,cost_usd,usage_provenance,measurement_verification,started_at,
                occurred_at)
            SELECT gen_random_uuid(),workspace_id,'PRACTICE_REVIEW','REVIEW_JOB',id,attempt,review_id,
                'CHAT',1,'PRICED',0.10,'PROXY','VERIFIED',now(),now() FROM review_job WHERE review_id=?
            """, review.getId())).isOne();
        var member = readLive(teamPath(), first);
        assertThat(slugs(member)).hasSize(2);
        for (var practice : member.path("practices")) {
            assertThat(practice.hasNonNull("listed")).isFalse();
            assertThat(practice.hasNonNull("finished")).isFalse();
            assertThat(practice.hasNonNull("reason")).isFalse();
        }
        var detail = read(teamPath(), first);
        assertThat(detail.path("practices")).isEmpty();
        assertThat(detail.hasNonNull("results")).isFalse();
        assertThat(detail.hasNonNull("runtime")).isFalse();
        assertThat(detail.hasNonNull("usage")).isFalse();
        assertThat(detail.path("cost").hasNonNull("costUsd")).isFalse();
        assertThat(detail.path("cost").path("priced").asBoolean()).isFalse();
        var staff = read(staffPath(), admin);
        assertThat(staff.path("runtime").path("jobs")).isNotEmpty();
        assertThat(staff.path("usage").path("calls").asLong()).isOne();
        assertThat(staff.path("cost").hasNonNull("costUsd")).isTrue();
        assertThat(readLive(staffPath(), admin).path("practices")).isEmpty();
        refused(teamPath(), second, HttpStatus.NOT_FOUND);
        refused(teamPath(), admin, HttpStatus.NOT_FOUND);

        jdbc.update("UPDATE practice SET feedback_mode='OFF' WHERE id=?", practiceOfSecond);
        assertThat(slugs(readLive(teamPath(), first)))
                .containsExactly(scenario.practice().getSlug());
        jdbc.update("DELETE FROM project_team_member WHERE team_id=? AND account_id=?", team, first);
        refused(teamPath(), first, HttpStatus.NOT_FOUND);
        jdbc.update("UPDATE review SET cancel_requested=true WHERE id=?", review.getId());
        assertThat(readLive(staffPath(), admin).path("stopping").asBoolean()).isTrue();
    }

    /**
     * The head of a review and its practices follow one rule. A result that the review did not accept yet, and an end
     * without a result, read alike on every way to the review.
     */
    @Test
    void shouldSayOnlyThatTheResultOfAFinishedPracticeFollows() {
        change(practiceOfFirst, "RUNNING");
        change(practiceOfSecond, "RUNNING");
        end(practiceOfFirst, "STAGED", null);

        var personal = read(staffPath(), admin);
        assertThat(statuses(personal.path("practices"))).containsExactlyInAnyOrder("RESULT_PENDING", "RUNNING");
        assertThat(statuses(personal.path("live").path("practices")))
                .containsExactlyInAnyOrder("RESULT_PENDING", "RUNNING");
        assertThat(personal.path("progress").path("practicesEnded").asInt()).isOne();
        assertThat(personal.path("progress").path("practicesTotal").asInt()).isEqualTo(2);

        end(practiceOfSecond, "WITHHELD", "SOURCES_MOVED");
        saysOnlyThatTheResultFollows(read(staffPath(), admin));

        var rows = new TeamReviewRows(client);
        rows.teamMentoring(ws, true);
        var team = rows.team(ws, first);
        rows.join(ws, team, admin);
        rows.readBy(review.getId(), team);
        saysOnlyThatTheResultFollows(read(staffPath(), admin));
        var member = read(teamPath(), first);
        assertThat(member.hasNonNull("progress")).isFalse();
        assertThat(member.path("practices")).isEmpty();
        var livePractices = member.path("live").path("practices");
        assertThat(statuses(livePractices)).containsExactly("RESULT_PENDING", "RESULT_PENDING");
        alike(livePractices);
        var coverage = read(staffPath() + "/coverage", admin).path("practices");
        alike(coverage);
        assertThat(coverage).allSatisfy(practice -> {
            assertThat(practice.path("item").path("status").asString()).isEqualTo("LISTED");
            assertThat(practice.path("item").path("reason").isNull()).isTrue();
        });

        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(Membership.WorkspaceRole.ADMIN), null));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(admin))
                        .build()));
        try {
            var got = call("get_review", Map.of("reviewId", review.getId().toString()));
            assertThat(statuses(got.path("practices"))).containsExactly("RESULT_PENDING", "RESULT_PENDING");
            alike(got.path("practices"));
            assertThat(call("list_reviews", Map.of())
                            .path("reviews")
                            .get(0)
                            .path("practiceCounts")
                            .toString())
                    .isEqualTo("{\"RESULT_PENDING\":2}");
        } finally {
            WorkspaceContextHolder.clearContext();
            SecurityContextHolder.clearContext();
        }
    }

    private void saysOnlyThatTheResultFollows(JsonNode detail) {
        assertThat(detail.path("progress").path("practicesEnded").asInt()).isEqualTo(2);
        for (var practices :
                List.of(detail.path("practices"), detail.path("live").path("practices"))) {
            assertThat(statuses(practices)).containsExactly("RESULT_PENDING", "RESULT_PENDING");
            alike(practices);
        }
    }

    /** The two practices differ in nothing but in which practice they are. */
    private static void alike(JsonNode practices) {
        var said = StreamSupport.stream(practices.spliterator(), false)
                .map(practice -> ((ObjectNode) practice.deepCopy())
                        .without(List.of(
                                "slug", "name", "practiceSlug", "practiceName", "practiceVersionId", "number", "item")))
                .toList();
        assertThat(said).hasSize(2);
        assertThat(said.get(0)).isEqualTo(said.get(1));
    }

    private static List<String> statuses(JsonNode practices) {
        return StreamSupport.stream(practices.spliterator(), false)
                .map(practice -> practice.path("status").asString())
                .toList();
    }

    /** What an attempt stores when it ends a practice, before the review ends. */
    private void end(long practice, String state, @Nullable String reason) {
        jdbc.update(
                "UPDATE review_item SET state=?, reason=? WHERE review_id=? AND practice_id=?",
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

    @Test
    void shouldKeepTheVisiblePracticeWithoutTotalsOfBothPractices() {
        var rows = new TeamReviewRows(client);
        rows.teamMentoring(ws, true);
        var team = rows.team(ws, first);
        rows.readBy(review.getId(), team);
        jdbc.update(
                "UPDATE review SET status='PARTIAL', stop_reason='SOURCES_MOVED', completed_at=now() WHERE id=?",
                review.getId());
        var before = read(teamPath(), first);
        assertThat(before.path("practices").size()).isEqualTo(2);
        assertThat(before.hasNonNull("results")).isTrue();
        assertThat(before.path("jobCount").asInt()).isPositive();
        assertThat(before.path("activeJobCount").asInt()).isPositive();
        assertThat(before.hasNonNull("progress")).isTrue();
        jdbc.update("UPDATE practice SET feedback_mode='OFF' WHERE id=?", practiceOfSecond);
        var after = read(teamPath(), first);
        assertThat(after.path("practices").size()).isOne();
        assertThat(slugs(after.path("live")))
                .containsExactly(scenario.practice().getSlug());
        assertThat(after.path("jobCount").asInt()).isZero();
        assertThat(after.path("activeJobCount").asInt()).isZero();
        for (String field : List.of("results", "progress", "stopReason")) {
            assertThat(after.hasNonNull(field)).as(field).isFalse();
        }
        var coverage = read(root() + "/team-projects/" + team + "/reviews/" + review.getId() + "/coverage", first);
        assertThat(coverage.path("practices").size()).isOne();
        assertThat(coverage.toString()).doesNotContain("SOURCES_MOVED");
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
        absorption.absorb(first, second);
        assertThat(slugs(readLive(ownPath(), first))).hasSize(2);
        refused(ownPath(), second, HttpStatus.NOT_FOUND);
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

    private String teamPath() {
        return root() + "/reviews/" + review.getId();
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
