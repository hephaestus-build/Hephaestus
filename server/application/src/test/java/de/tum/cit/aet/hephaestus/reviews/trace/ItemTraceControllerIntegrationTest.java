package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class ItemTraceControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewStarts starts;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    private String body(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void traceIsRootedInTheItemLedger() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        get("/practices/items/" + r.getItemId() + "/trace")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(r.getItemId()));
    }

    @Test
    void shouldShowTheInheritedModeWhenTheWorkspaceHasNoDefault(@Autowired JdbcTemplate jdbc) {
        String path = "/practices/items/" + scenario.item().getId() + "/trace";
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices[0].practiceSlug")
                .isEqualTo(scenario.practice().getSlug())
                .jsonPath("$.practices[0].feedbackMode")
                .isEqualTo("AUTOMATIC");

        long workspace = scenario.workspace().getId();
        var group = jdbc.queryForObject(
                "INSERT INTO practice_group(workspace_id,slug,name) VALUES (?, 'trace','Trace') RETURNING id",
                Long.class,
                workspace);
        jdbc.update(
                "UPDATE practice SET group_id=?, feedback_mode='OFF', sending_decided=true WHERE workspace_id=? AND id=?",
                group,
                workspace,
                scenario.practice().getId());
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices[0].feedbackMode")
                .isEqualTo("OFF");
    }

    /** An event without consent waits before it expires. One that no practice could review is withheld at once. */
    @Test
    void shouldShowStaffTheSameEventWhetherOrNotAPersonsSettingKeptItFromAReview(@Autowired JdbcTemplate jdbc) {
        var workspace = scenario.workspace().getId();
        var item = scenario.item().getId();
        var event = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by) VALUES (?,?,?,'scm.pull_request.updated','trace-v1',now(),'WEBHOOK')",
                event,
                workspace,
                item);
        String path = "/practices/items/" + item + "/trace";
        assertThat(body(path))
                .contains("\"state\":\"RECORDED\"", "\"decidedAt\":null")
                .doesNotContain("retryAt");
        OccasionHistory.decide(event, "WAITING", "MODEL_UNAVAILABLE", Instant.parse("2026-09-11T13:15:00Z"));
        assertThat(body(path)).contains("MODEL_UNAVAILABLE").doesNotContain("retryAt");
        when(starts.enabled()).thenReturn(true);
        assertThat(body(path))
                .contains("\"state\":\"WAITING\"", "MODEL_UNAVAILABLE", "\"retryAt\":\"2026-09-11T13:15:00Z\"");

        var shown = new ArrayList<String>();
        for (var stored : List.of(
                List.of("WAITING", "CONSENT_WITHHELD"),
                List.of("EXPIRED", "CONSENT_WITHHELD"),
                List.of("WITHHELD", "MEMBER_AI_DECLINED"),
                List.of("WITHHELD", "NO_ACTIVE_PRACTICE"))) {
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .update(
                                    "UPDATE review_occasion SET state=?,reason=? WHERE workspace_id=? AND id=?",
                                    stored.get(0),
                                    stored.get(1),
                                    workspace,
                                    event))
                    .isEqualTo(1);
            shown.add(body(path));
        }

        assertThat(shown).containsOnly(shown.getLast());
        assertThat(shown.getLast()).doesNotContain("retryAt");
        assertThat(shown.getLast()).contains(event.toString(), "\"state\":\"WITHHELD\"", "NO_ACTIVE_PRACTICE");
    }

    @Test
    void shouldGiveADonePracticeTheRefusalOfItsObservationUntilTheMembershipIsErased(@Autowired JdbcTemplate jdbc) {
        var result = data.operationalResult(scenario, ResultOutcome.MET, Instant.now());
        long workspace = result.getWorkspaceId();
        UUID review = result.getReviewId();
        refuseObservationOfASecondPractice(result, jdbc);
        String path = "/practices/items/" + result.getItemId() + "/trace";
        String kept = "$.practices[?(@.practiceSlug=='" + scenario.practice().getSlug() + "')].withheldReasons[*]";

        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices.length()")
                .isEqualTo(2)
                .jsonPath("$.practices[*].withheldReasons[*].reason")
                .isEqualTo("quote_unverified")
                .jsonPath(kept)
                .isEmpty();

        // An erasure that removes the membership removes the refusal with it.
        jdbc.update(
                "DELETE FROM review_item WHERE workspace_id=? AND review_id=? AND state='WITHHELD'", workspace, review);
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices[*].withheldReasons[*]")
                .isEmpty();
    }

    @Test
    void shouldHideTheReasonOfAPersonalRefusalFromStaffAndKeepTheMembersTrace(@Autowired JdbcTemplate jdbc) {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        String item = "/practices/items/" + result.getItemId();
        String own = item + "/own-trace?reviewId=" + result.getReviewId();
        String before = body(own);
        refuseObservationOfASecondPractice(result, jdbc);

        assertThat(body(own)).isEqualTo(before);
        assertThat(body(item + "/trace")).doesNotContain("quote_unverified");
        get(item + "/trace")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices.length()")
                .isEqualTo(2)
                .jsonPath("$.practices[*].withheldReasons[*].reason")
                .isEqualTo("RESULT_WITHHELD")
                .jsonPath("$.practices[?(@.results != null)]")
                .isEmpty();
        get("/practices/reviews/" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices.length()")
                .isEqualTo(2)
                .jsonPath("$.practices[?(@.reason=='quote_unverified')]")
                .isEmpty();
    }

    /** Adds a done practice to the review of {@code result}, whose observation Hephaestus refused. */
    private void refuseObservationOfASecondPractice(Result result, JdbcTemplate jdbc) {
        data.withheldAtCreation(scenario, result);
        long workspace = result.getWorkspaceId();
        UUID review = result.getReviewId();
        jdbc.update("UPDATE review_practice SET status='DONE' WHERE workspace_id=? AND review_id=?", workspace, review);
        assertThat(jdbc.update(
                        "UPDATE review_item SET reason='quote_unverified'"
                                + " WHERE workspace_id=? AND review_id=? AND state='WITHHELD'",
                        workspace,
                        review))
                .isOne();
    }

    @Test
    void foreignItemIsNotFound() {
        var other = data.scenario();
        get("/practices/items/" + other.item().getId() + "/trace")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void ownTraceNeedsAReviewFromTheSelectedItem() {
        var r = data.result(data.scenario(), ResultOutcome.MET, Instant.now());
        get("/practices/items/" + scenario.item().getId() + "/own-trace?reviewId=" + r.getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldFindTheReviewThatAMemberRequestedOnAnItemButNoPrivateReview(
            @Autowired ResultRepository results,
            @Autowired JdbcTemplate jdbc,
            @Autowired TransactionTemplate transactions,
            @Autowired TeamStorageData submitted) {
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        // The member is in no result, so only the request can lead to a review.
        long member = Objects.requireNonNull(data.member(workspace).getId());
        var requested = data.requestedReview(scenario, ReviewStatus.COMPLETE, member);
        var board = new PrivateReviewRows(jdbc, transactions, submitted)
                .review(data.onOtherWork(scenario), member, "A board", Instant.now());

        assertThat(results.latestOwnTraceId(workspace, scenario.item().getId(), member))
                .contains(requested.getId());
        assertThat(results.latestOwnTraceId(workspace, board.itemId(), member)).isEmpty();
    }
}
