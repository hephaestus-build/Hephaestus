package de.tum.cit.aet.hephaestus.operations.practices.research;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A research dataset holds no result, feedback or review of a team review, even for a consenting person (ADR 0167
 * decision 3). A review from before the audience columns stays in it.
 */
class TeamReviewResearchDatasetIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResearchDatasetRepository dataset;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shouldHoldNothingOfATeamReview() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        long ws = scm.workspace().getId();
        long developer = Objects.requireNonNull(scm.account().getId());
        var rows = new TeamReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        var shown = data.result(scm, ResultOutcome.NOT_MET, at);
        var ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
        rows.readBy(ofTeam.getReviewId(), rows.team(ws, developer));
        var shownFeedback = rows.feedback(shown.getReviewId(), shown, "ON_WORK", "DELIVERED", null, true);
        var teamFeedback = rows.feedback(ofTeam.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        // The dataset's own team filter, behind the basis trigger: feedback of a shown review resting on a team result.
        var restsOnTeam =
                rows.feedbackAcrossTheBoundary(shown.getReviewId(), ofTeam, "CONVERSATION", "DELIVERED", null, true);
        Long[] accounts = {developer};
        var from = at.minusSeconds(600);
        var to = Instant.now().plusSeconds(600);

        assertThat(dataset.results(ws, accounts, from, to))
                .extracting(ResearchDatasetRepository.ResultRow::getId)
                .containsExactly(shown.getId());
        assertThat(dataset.countResults(ws, accounts, from, to)).isEqualTo(1);
        assertThat(dataset.feedback(ws, accounts, from, to))
                .extracting(ResearchDatasetRepository.FeedbackRow::getId)
                .containsExactly(shownFeedback)
                .doesNotContain(teamFeedback, restsOnTeam);
        assertThat(dataset.countFeedback(ws, accounts, from, to)).isEqualTo(1);
        assertThat(dataset.reviews(ws, accounts, from, to))
                .extracting(ResearchDatasetRepository.ReviewRow::getId)
                .containsExactly(shown.getReviewId());
    }
}
