package de.tum.cit.aet.hephaestus.operations.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource.Phase;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ResultRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * The parts that the owners of the research rows implement return the rows of one window, with the audience rules and
 * the redaction of their owners. A research dataset holds no result, feedback or review of a team review, even for a
 * consenting person (ADR 0167 decision 3). A review from before the audience columns stays in it.
 */
class ResearchDatasetSourcesIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private List<ResearchDatasetSource> sources;

    @Autowired
    private JdbcClient jdbc;

    private List<ResearchDatasetSource> inOrder() {
        return sources.stream()
                .sorted(Comparator.comparing(ResearchDatasetSource::phase))
                .toList();
    }

    private ResearchRows read(ResearchWindow window) {
        var rows = ResearchRows.NONE;
        for (var source : inOrder()) rows = source.read(window, rows);
        return rows;
    }

    @Test
    void shouldHaveOnePartForEachPhaseFromItsOwner() {
        assertThat(sources)
                .extracting(
                        ResearchDatasetSource::phase,
                        source -> source.getClass().getName().replaceAll(".*hephaestus\\.(\\w+)\\..*", "$1"))
                .containsExactlyInAnyOrder(
                        tuple(Phase.RESULTS, "reviews"),
                        tuple(Phase.FEEDBACK, "mentor"),
                        tuple(Phase.REVIEWS, "reviews"),
                        tuple(Phase.CATALOG, "practices"));
    }

    @Test
    void shouldHoldNothingOfATeamReview() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        long ws = scm.workspace().getId();
        long developer = Objects.requireNonNull(scm.account().getId());
        var teamRows = new TeamReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        var shown = data.result(scm, ResultOutcome.NOT_MET, at);
        var ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
        teamRows.readBy(ofTeam.getReviewId(), teamRows.team(ws, developer));
        var shownFeedback = teamRows.feedback(shown.getReviewId(), shown, "ON_WORK", "DELIVERED", null, true);
        var teamFeedback = teamRows.feedback(ofTeam.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        // The dataset's own team filter, behind the basis trigger: feedback of a shown review resting on a team result.
        var restsOnTeam = teamRows.feedbackAcrossTheBoundary(
                shown.getReviewId(), ofTeam, "CONVERSATION", "DELIVERED", null, true);

        var rows = read(new ResearchWindow(
                ws, List.of(developer), at.minusSeconds(600), Instant.now().plusSeconds(600)));

        assertThat(rows.results()).extracting(ResultRow::id).containsExactly(shown.getId());
        assertThat(rows.feedback())
                .extracting(FeedbackRow::id)
                .containsExactly(shownFeedback)
                .doesNotContain(teamFeedback, restsOnTeam);
        assertThat(rows.reviews()).extracting(ReviewRow::id).containsExactly(shown.getReviewId());
    }

    @Test
    void shouldReadTheRowsOfEachOwnerForTheAccountsOfTheWindowOnly() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        long ws = scm.workspace().getId();
        long developer = Objects.requireNonNull(scm.account().getId());
        var other = data.member(ws);
        var at = Instant.now().minusSeconds(3600);
        var own = data.result(scm, ResultOutcome.NOT_MET, at);
        var ownFeedback = new TeamReviewRows(jdbc).feedback(own.getReviewId(), own, "ON_WORK", "DELIVERED", null, true);
        var window = new ResearchWindow(
                ws, List.of(developer), at.minusSeconds(600), Instant.now().plusSeconds(600));
        var rows = read(window);

        assertThat(rows.results()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(own.getId());
            assertThat(row.developerId()).isEqualTo(developer);
        });
        assertThat(rows.feedback()).extracting(FeedbackRow::id).containsExactly(ownFeedback);
        assertThat(rows.basis()).extracting(ResearchRows.BasisRow::feedbackId).containsOnly(ownFeedback);
        assertThat(rows.reviews()).extracting(ReviewRow::id).containsExactly(own.getReviewId());
        assertThat(rows.practices()).extracting(ResearchRows.PracticeRow::id).containsExactly(own.getPracticeId());

        var nobody = read(
                new ResearchWindow(ws, List.of(Objects.requireNonNull(other.getId())), window.from(), window.to()));
        assertThat(nobody.results()).isEmpty();
        assertThat(nobody.feedback()).isEmpty();
        assertThat(nobody.reviews()).isEmpty();
        assertThat(nobody.practices()).isEmpty();
    }

    @Test
    void shouldRefuseAWindowThatHoldsTooManyRecords() {
        var window = new ResearchWindow(1L, List.of(), Instant.EPOCH, Instant.now());

        window.requireWithin(ResearchWindow.Limit.RESULTS, ResearchWindow.Limit.RESULTS.rows());
        assertThatThrownBy(() -> window.requireWithin(ResearchWindow.Limit.RESULTS, 200_001L))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> window.requireWithin(ResearchWindow.Limit.FEEDBACK, 100_001L))
                .isInstanceOf(ResponseStatusException.class);
    }
}
