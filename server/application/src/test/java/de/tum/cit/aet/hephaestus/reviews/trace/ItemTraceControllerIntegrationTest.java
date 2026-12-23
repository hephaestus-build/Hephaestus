package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class ItemTraceControllerIntegrationTest extends BaseIntegrationTest {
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
                "INSERT INTO practice_group(workspace_id,slug,name,feedback_mode) VALUES (?, 'trace','Trace','OFF') RETURNING id",
                Long.class,
                workspace);
        jdbc.update(
                "UPDATE practice SET group_id=? WHERE workspace_id=? AND id=?",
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
    void shouldGiveNoRefusalOfAnObservationOfAPersonalReview(@Autowired JdbcTemplate jdbc) {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        refuseObservationOfASecondPractice(result, jdbc);

        get("/practices/items/" + result.getItemId() + "/trace")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices.length()")
                .isEqualTo(2)
                .jsonPath("$.practices[*].withheldReasons[*]")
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
}
