package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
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

    private TeamReviewRows rows;
    private long ws;
    private Result older;
    private Result ofTeam;
    private Result ofOtherTeam;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        ws = scm.workspace().getId();
        rows = new TeamReviewRows(jdbc);
        long member = Objects.requireNonNull(scm.account().getId());
        var at = Instant.now().minusSeconds(3600);
        older = data.result(scm, ResultOutcome.NOT_MET, at);
        ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(1));
        rows.readBy(ofTeam.getReviewId(), rows.team(ws, member));
        ofOtherTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(2));
        rows.readBy(ofOtherTeam.getReviewId(), rows.team(ws, member));
    }

    @Test
    void shouldCountFeedbackOnTheWorkAndThePracticePageButNoneOfAConversation() {
        withheld(older, "ON_WORK");
        withheld(older, "PRACTICE_PAGE");
        withheld(older, "CONVERSATION");

        assertThat(byReview(TeamContent.NONE, older)).isEqualTo(Map.of(older.getReviewId(), withheld(2)));
        assertThat(byResult(TeamContent.NONE, older)).isEqualTo(Map.of(older.getId(), withheld(2)));
    }

    @Test
    void shouldLeaveOutFeedbackOfAnEndedTeamReviewAndFeedbackThatRestsOnItsResult() {
        withheld(ofTeam, "ON_WORK");
        withheld(ofOtherTeam, "ON_WORK");
        acrossTheBoundary(ofOtherTeam, ofTeam);
        acrossTheBoundary(ofTeam, ofOtherTeam);

        assertThat(byReview(TeamContent.NONE, ofTeam, ofOtherTeam))
                .isEqualTo(Map.of(ofTeam.getReviewId(), withheld(2), ofOtherTeam.getReviewId(), withheld(2)));
        assertThat(byResult(TeamContent.NONE, ofTeam, ofOtherTeam))
                .isEqualTo(Map.of(ofTeam.getId(), withheld(2), ofOtherTeam.getId(), withheld(2)));

        var ended = new TeamContent(Set.of(), Set.of(ofTeam.getReviewId()));
        assertThat(byReview(ended, ofTeam, ofOtherTeam)).isEqualTo(Map.of(ofOtherTeam.getReviewId(), withheld(1)));
        assertThat(byResult(ended, ofTeam, ofOtherTeam)).isEqualTo(Map.of(ofOtherTeam.getId(), withheld(1)));
    }

    @Test
    void shouldCountFeedbackOfAReviewWithoutATeamAlsoWhenItsIdIsAmongTheEndedOnes() {
        withheld(older, "ON_WORK");

        var ended = new TeamContent(Set.of(), Set.of(older.getReviewId()));

        assertThat(byReview(ended, older)).isEqualTo(Map.of(older.getReviewId(), withheld(1)));
        assertThat(byResult(ended, older)).isEqualTo(Map.of(older.getId(), withheld(1)));
    }

    @Test
    void shouldCountOnlyTheReviewsAndResultsThatAreAskedFor() {
        withheld(older, "ON_WORK");
        withheld(ofTeam, "ON_WORK");

        assertThat(byReview(TeamContent.NONE, older)).isEqualTo(Map.of(older.getReviewId(), withheld(1)));
        assertThat(byResult(TeamContent.NONE, older)).isEqualTo(Map.of(older.getId(), withheld(1)));
    }

    @Test
    void shouldCountNoFeedbackOfAnotherWorkspace() {
        withheld(older, "ON_WORK");
        long other = data.scenario().workspace().getId();

        assertThat(counts.byReview(other, Set.of(older.getReviewId()), TeamContent.NONE, false))
                .isEmpty();
        assertThat(counts.byResult(other, Set.of(older.getId()), TeamContent.NONE, false))
                .isEmpty();
    }

    @Test
    void shouldReadTheCountsOfAPageInOneIndexedStatement() {
        withheld(ofTeam, "ON_WORK");
        withheld(ofOtherTeam, "ON_WORK");
        var ended = new TeamContent(Set.of(), Set.of(ofTeam.getReviewId()));

        var ofReviews = reads.measure(() -> byReview(ended, ofTeam, ofOtherTeam));
        var ofResults = reads.measure(() -> byResult(ended, ofTeam, ofOtherTeam));

        assertThat(ofReviews.cost().statements()).isOne();
        assertThat(ofResults.cost().statements()).isOne();
        assertThat(plans.fullScans(ofReviews.sql())).isEmpty();
        assertThat(plans.fullScans(ofResults.sql())).isEmpty();
    }

    private Map<UUID, ReviewFeedbackCountsDTO> byReview(TeamContent content, Result... results) {
        return counts.byReview(
                ws, Set.of(results).stream().map(Result::getReviewId).toList(), content, false);
    }

    private Map<UUID, ReviewFeedbackCountsDTO> byResult(TeamContent content, Result... results) {
        return counts.byResult(ws, Set.of(results).stream().map(Result::getId).toList(), content, false);
    }

    private void withheld(Result result, String destination) {
        rows.feedback(result.getReviewId(), result, destination, "WITHHELD", "ITEM_MERGED", false);
    }

    /** Feedback of one team's review that rests on another team's result, which the basis trigger refuses. */
    private void acrossTheBoundary(Result ofReview, Result basis) {
        rows.feedbackAcrossTheBoundary(ofReview.getReviewId(), basis, "ON_WORK", "WITHHELD", "ITEM_MERGED", false);
    }

    private static ReviewFeedbackCountsDTO withheld(int count) {
        return new ReviewFeedbackCountsDTO(0, 0, 0, count, 0, 0, 0);
    }
}
