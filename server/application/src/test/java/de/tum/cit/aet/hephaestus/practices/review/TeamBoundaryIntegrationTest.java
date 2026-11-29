package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultHistoryRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.trace.ItemTraceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A team review's result never reaches a review of another team, or of no team, through the rows they share: reuse, a
 * review item's result, the scan report's previous result, an assignment's history, the item trace and the baseline
 * (ADR 0167 decision 3; REVIEWS-CONTRACT rule 2). Each case keeps its control: reviews without a team read as before.
 */
class TeamBoundaryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ResultHistoryRepository history;

    @Autowired
    private ItemTraceRepository traces;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private JdbcClient jdbc;

    private Scenario scm;
    private UUID teamA;
    private UUID teamB;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario(DefinitionTestFixtures.definition());
        teamA = team();
        teamB = team();
    }

    @Test
    void shouldNeverReuseAResultAcrossATeamBoundary() {
        Result ofTeam = teamResult(teamA);
        assertThat(reusable(reader(null), ofTeam)).as("a review of no team").isFalse();
        assertThat(reusable(reader(teamB), ofTeam))
                .as("a review of another team")
                .isFalse();
        assertThat(reusable(reader(teamA), ofTeam)).as("the same team").isTrue();

        ended(ofTeam);
        Result ofNoTeam = data.result(scm, ResultOutcome.NOT_MET, hourAgo());
        assertThat(reusable(reader(teamA), ofNoTeam))
                .as("a team review, from a review of no team")
                .isFalse();
        assertThat(reusable(reader(null), ofNoTeam))
                .as("reviews without a team, also older ones without an audience, reuse as before")
                .isTrue();
    }

    @Test
    void shouldRefuseAReviewItemThatNamesAResultAcrossATeamBoundary() {
        Result ofTeam = ended(teamResult(teamA));
        Result ofNoTeam = data.result(scm, ResultOutcome.NOT_MET, hourAgo());

        assertThatThrownBy(() -> point(reader(null), ofTeam))
                .hasStackTraceContaining("a review item names only a result of a review with its team");
        assertThatThrownBy(() -> point(reader(teamB), ofTeam))
                .hasStackTraceContaining("a review item names only a result of a review with its team");
        assertThatThrownBy(() -> point(reader(teamA), ofNoTeam))
                .hasStackTraceContaining("a review item names only a result of a review with its team");
    }

    @Test
    void shouldShowAsPreviousOnlyACurrentResultOfTheSameTeam() {
        Result ofTeam = data.resultWithoutPerson(scm, ResultOutcome.NOT_MET, hourAgo());
        readBy(ofTeam.getReviewId(), teamA);
        long item = ofTeam.getItemId();

        assertThat(previous(reader(null), item)).as("a scan of no team").isEmpty();
        assertThat(previous(reader(teamB), item)).as("a review of another team").isEmpty();
        assertThat(previous(reader(teamA), item)).containsExactly(ofTeam.getId());

        ended(ofTeam);
        Result ofNoTeam = data.resultWithoutPerson(scm, ResultOutcome.NOT_MET, hourAgo());
        assertThat(previous(reader(null), item))
                .as("as before for reviews without a team")
                .containsExactly(ofNoTeam.getId());
        assertThat(previous(reader(teamA), item)).isEmpty();
    }

    @Test
    void shouldGiveAnAssignmentOnlyTheHistoryOfItsTeam() {
        Result ofNoTeam = ended(data.result(scm, ResultOutcome.MET, hourAgo().minusSeconds(60)));
        Result ofTeam = teamResult(teamA);

        assertThat(assignmentHistory(reader(null), ofTeam)).containsExactly(ofNoTeam.getId());
        assertThat(assignmentHistory(reader(teamB), ofTeam)).isEmpty();
        assertThat(assignmentHistory(reader(teamA), ofTeam)).containsExactly(ofTeam.getId());
    }

    @Test
    void shouldLeaveTeamReviewsOutOfTheItemTrace() {
        Result ofNoTeam = ended(data.result(scm, ResultOutcome.MET, hourAgo().minusSeconds(60)));
        Result ofTeam = teamResult(teamA);
        long ws = scm.workspace().getId();
        long item = scm.item().getId();

        assertThat(results.findOutsideTeamReviews(ws, item))
                .extracting(Result::getId)
                .containsExactly(ofNoTeam.getId());
        assertThat(traces.reviewsForItem(ws, item))
                .extracting(Review::getId)
                .contains(ofNoTeam.getReviewId())
                .doesNotContain(ofTeam.getReviewId());
    }

    @Test
    void shouldNotTakeATeamReviewWithoutASetupAsTheBaselineOfAScan() {
        Result ofNoTeam = ended(data.result(scm, ResultOutcome.MET, hourAgo().minusSeconds(60)));
        Result ofTeam = data.result(scm, ResultOutcome.NOT_MET, hourAgo());
        scan(ofNoTeam.getReviewId());
        scan(ofTeam.getReviewId());
        readBy(ofTeam.getReviewId(), teamA, "REPOSITORY_COMMIT");

        assertThat(reviews.findByWorkspaceIdAndItemIdAndKindAndSetupIdIsNullAndAudienceTeamIdIsNullOrderByOrderedAtDesc(
                        scm.workspace().getId(), scm.item().getId(), ReviewKind.SCAN))
                .as("a team review whose setup was deleted has no setup, and stays out of the no-setup baseline")
                .extracting(Review::getId)
                .containsExactly(ofNoTeam.getReviewId());
    }

    private UUID team() {
        UUID team = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, :name, now())")
                .param("id", team)
                .param("ws", scm.workspace().getId())
                .param("name", team.toString())
                .update();
        return team;
    }

    /** A result of a review that team {@code team} reads. */
    private Result teamResult(UUID team) {
        Result result = data.result(scm, ResultOutcome.NOT_MET, hourAgo());
        readBy(result.getReviewId(), team);
        return result;
    }

    /** A queued review of the same item, read by {@code team}, or by no team when it is null. */
    private Review reader(@Nullable UUID team) {
        long developer = Objects.requireNonNull(scm.account().getId());
        Review review = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        if (team != null) readBy(review.getId(), team);
        return review;
    }

    private void readBy(UUID review, UUID team) {
        readBy(review, team, "ITEM_REVISION");
    }

    /** A review gets its audience and its kind of version once, so a scan is a scan before it gets them. */
    private void readBy(UUID review, UUID team, String versionKind) {
        jdbc.sql("UPDATE review SET version_kind = :kind, audience = 'TEAM', audience_team_id = :team WHERE id = :id")
                .param("kind", versionKind)
                .param("team", team)
                .param("id", review)
                .update();
    }

    private boolean reusable(Review reader, Result candidate) {
        return results.findReuseCandidate(
                        candidate.getWorkspaceId(),
                        reader.getId(),
                        candidate.getPracticeId(),
                        Objects.requireNonNull(candidate.getPracticeVersionId()),
                        candidate.getItemId(),
                        Objects.requireNonNull(reader.getItemVersion()),
                        candidate.getDeveloperId())
                .isPresent();
    }

    private void point(Review reader, Result result) {
        jdbc.sql("UPDATE review_item SET state = 'REUSED', result_id = :result WHERE review_id = :review")
                .param("result", result.getId())
                .param("review", reader.getId())
                .update();
    }

    /** One current result per practice and item: end one before the next of the same pair. */
    private Result ended(Result result) {
        jdbc.sql("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = :id")
                .param("id", result.getId())
                .update();
        return result;
    }

    private List<UUID> previous(Review reader, long item) {
        return results.findCurrentWithoutPersonFor(scm.workspace().getId(), List.of(item), reader.getId()).stream()
                .map(Result::getId)
                .toList();
    }

    private List<UUID> assignmentHistory(Review reader, Result of) {
        return history
                .forAssignment(
                        of.getWorkspaceId(),
                        reader.getId(),
                        of.getItemId(),
                        of.getPracticeId(),
                        of.getDeveloperId(),
                        PageRequest.of(0, 20))
                .stream()
                .map(Result::getId)
                .toList();
    }

    private void scan(UUID review) {
        jdbc.sql("UPDATE review SET kind = 'SCAN', budget_usd = 1 WHERE id = :id")
                .param("id", review)
                .update();
    }

    private static Instant hourAgo() {
        return Instant.now().minus(Duration.ofHours(1));
    }
}
