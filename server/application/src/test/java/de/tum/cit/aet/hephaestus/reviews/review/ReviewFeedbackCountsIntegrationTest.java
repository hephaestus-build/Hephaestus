package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each condition of which feedback the review pages count, alone, for the counts per review and per result. */
class ReviewFeedbackCountsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewFeedbackCounts counts;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlReadMeasurement reads;

    private BoardReviewRows rows;
    private long ws;
    private Result older;
    private Result newer;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        ws = scm.workspace().getId();
        rows = new BoardReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        older = data.result(scm, ResultOutcome.NOT_MET, at);
        newer = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(1));
    }

    @Test
    void shouldCountFeedbackOnTheWorkAndThePracticePageButNoneOfAConversation() {
        withheld(older, "ON_WORK");
        withheld(older, "PRACTICE_PAGE");
        withheld(older, "CONVERSATION");

        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), withheld(2)));
        assertThat(byResult(older)).isEqualTo(Map.of(older.getId(), withheld(2)));
    }

    @Test
    void shouldCountOnlyTheReviewsAndResultsThatAreAskedFor() {
        withheld(older, "ON_WORK");
        withheld(newer, "ON_WORK");

        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), withheld(1)));
        assertThat(byResult(older)).isEqualTo(Map.of(older.getId(), withheld(1)));
    }

    @Test
    void shouldCountNoFeedbackOfAnotherWorkspace() {
        withheld(older, "ON_WORK");
        long other = data.scenario().workspace().getId();

        assertThat(counts.byReview(other, Set.of(older.getReviewId()))).isEmpty();
        assertThat(counts.byResult(other, Set.of(older.getId()))).isEmpty();
    }

    @Test
    void shouldReadTheCountsOfAPageInOneIndexedStatement() {
        withheld(older, "ON_WORK");
        withheld(newer, "ON_WORK");

        var ofReviews = reads.measure(() -> byReview(older, newer));
        var ofResults = reads.measure(() -> byResult(older, newer));

        assertThat(ofReviews.cost().statements()).isOne();
        assertThat(ofResults.cost().statements()).isOne();
        assertThat(plans.fullScans(ofReviews.sql())).isEmpty();
        assertThat(plans.fullScans(ofResults.sql())).isEmpty();
    }

    private Map<UUID, ReviewFeedbackCountsDTO> byReview(Result... results) {
        return counts.byReview(
                ws, Set.of(results).stream().map(Result::getReviewId).toList());
    }

    private Map<UUID, ReviewFeedbackCountsDTO> byResult(Result... results) {
        return counts.byResult(ws, Set.of(results).stream().map(Result::getId).toList());
    }

    private void withheld(Result result, String destination) {
        rows.feedback(result.getReviewId(), result, destination, "WITHHELD", "ITEM_MERGED", false);
    }

    private static ReviewFeedbackCountsDTO withheld(int count) {
        return new ReviewFeedbackCountsDTO(0, 0, 0, count, 0, 0, 0);
    }
}
