package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.TeamFeedbackAudience;
import de.tum.cit.aet.hephaestus.mentor.feedback.TextSource;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Each form of {@link TeamAudience} leaves out exactly the content of a team review: a review from before the audience
 * columns and an operational review read as before (ADR 0167 decision 3).
 */
class TeamAudienceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ResultRepository results;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackBasisRepository bases;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlReadMeasurement reads;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private Scenario scm;
    private long ws;
    private UUID team;
    private Result older;
    private Result operational;
    private Result ofTeam;
    private UUID olderFeedback;
    private UUID operationalFeedback;
    private UUID teamFeedback;
    private UUID restsOnTeam;
    private UUID ofTeamReview;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        var rows = new TeamReviewRows(jdbc);
        team = rows.team(ws, Objects.requireNonNull(scm.account().getId()));
        var at = Instant.now().minusSeconds(3600);
        older = data.result(scm, ResultOutcome.NOT_MET, at);
        operational = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(1));
        rows.audience(operational.getReviewId(), ReviewAudience.OPERATIONAL, null);
        ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(2));
        rows.readBy(ofTeam.getReviewId(), team);
        olderFeedback = feedbackOn(older.getReviewId(), older);
        operationalFeedback = feedbackOn(operational.getReviewId(), operational);
        teamFeedback = feedbackOn(ofTeam.getReviewId(), ofTeam);
        // The fragments' team filter, behind the basis trigger: feedback of another review resting on a team result,
        // and feedback of a team review resting on another result.
        restsOnTeam = feedbackRow(operational.getReviewId(), ofTeam);
        rows.basisAcrossTheBoundary(restsOnTeam, ofTeam, 0);
        ofTeamReview = feedbackRow(ofTeam.getReviewId(), older);
        rows.basisAcrossTheBoundary(ofTeamReview, older, 0);
    }

    @Test
    void shouldDropOnlyTheReviewRowOfATeamReview() {
        var shown = jdbc.sql("SELECT q.id FROM review q WHERE q.workspace_id = :ws AND " + TeamAudience.REVIEW_Q)
                .param("ws", ws)
                .query(UUID.class)
                .list();
        assertThat(shown)
                .contains(older.getReviewId(), operational.getReviewId())
                .doesNotContain(ofTeam.getReviewId());
        assertThat(TeamAudience.shown(reviews.findById(ofTeam.getReviewId()).orElseThrow()))
                .isFalse();
        assertThat(TeamAudience.shown(reviews.findById(older.getReviewId()).orElseThrow()))
                .as("a review from before the audience columns")
                .isTrue();
        assertThat(TeamAudience.shown(
                        reviews.findById(operational.getReviewId()).orElseThrow()))
                .isTrue();
    }

    @Test
    void shouldDropTheResultsOfATeamReviewInSqlAndJpql() {
        var sql = jdbc.sql("SELECT r.id FROM result r WHERE r.workspace_id = :ws AND " + TeamAudience.RESULT)
                .param("ws", ws)
                .query(UUID.class)
                .list();
        var jpql = transactions.execute(status -> Objects.requireNonNull(entities)
                .createQuery(
                        "SELECT r.id FROM Result r WHERE r.workspaceId = :ws AND " + TeamAudience.JPQL_RESULT,
                        UUID.class)
                .setParameter("ws", ws)
                .getResultList());

        assertThat(sql).containsExactlyInAnyOrder(older.getId(), operational.getId());
        assertThat(jpql).containsExactlyInAnyOrder(older.getId(), operational.getId());
        assertThat(results.findShown(ofTeam.getId(), ws)).isEmpty();
        assertThat(results.findShown(older.getId(), ws)).isPresent();
    }

    @Test
    void shouldDropFeedbackOfATeamReviewOrOnATeamResultInEveryForm() {
        var sql = jdbc.sql("SELECT f.id FROM feedback f WHERE f.workspace_id = :ws AND " + TeamAudience.FEEDBACK)
                .param("ws", ws)
                .query(UUID.class)
                .list();
        var jpql = transactions.execute(status -> Objects.requireNonNull(entities)
                .createQuery(
                        "SELECT f.id FROM Feedback f WHERE f.workspaceId = :ws AND " + TeamAudience.JPQL_FEEDBACK,
                        UUID.class)
                .setParameter("ws", ws)
                .getResultList());
        var criteria = transactions.execute(status -> {
            var em = Objects.requireNonNull(entities);
            var cb = em.getCriteriaBuilder();
            var query = cb.createQuery(UUID.class);
            var row = query.from(Feedback.class);
            query.select(row.<UUID>get("id"))
                    .where(
                            cb.equal(row.get("workspaceId"), ws),
                            TeamFeedbackAudience.feedbackShown().toPredicate(row, query, cb));
            return em.createQuery(query).getResultList();
        });

        for (var shown : List.of(sql, Objects.requireNonNull(jpql), Objects.requireNonNull(criteria))) {
            assertThat(shown)
                    .containsExactlyInAnyOrder(olderFeedback, operationalFeedback)
                    .doesNotContain(teamFeedback, restsOnTeam, ofTeamReview);
        }
    }

    @Test
    void shouldReadEachFragmentThroughAnIndex() {
        long developer = Objects.requireNonNull(older.getDeveloperId());
        var standings =
                reads.measure(() -> results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false, false));
        var cohort = reads.measure(() -> results.developersSince(ws, Instant.EPOCH));

        assertThat(standings.value())
                .extracting(row -> row.id())
                .contains(older.getId())
                .doesNotContain(ofTeam.getId());
        assertThat(cohort.sql()).isNotEmpty();
        assertThat(plans.fullScans(standings.sql())).isEmpty();
        assertThat(plans.fullScans(cohort.sql())).isEmpty();
        assertThat(plans.fullScans(List.of(
                        "SELECT r.id FROM result r WHERE r.workspace_id = ? AND r.id = ? AND " + TeamAudience.RESULT,
                        "SELECT f.id FROM feedback f WHERE f.workspace_id = ? AND f.id = ? AND "
                                + TeamAudience.FEEDBACK)))
                .isEmpty();
    }

    @Test
    void shouldFindOnlyTheSubmittedReviewsOfTheReadableTeamsThatHoldResults() {
        var rows = new TeamReviewRows(jdbc);
        rows.audience(ofTeam.getReviewId(), "SUBMITTED_VERSION", ReviewAudience.TEAM, team);
        var at = Instant.now().minusSeconds(60);
        var otherTeam = rows.team(ws, Objects.requireNonNull(scm.account().getId()));
        var ofOtherTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
        rows.audience(ofOtherTeam.getReviewId(), "SUBMITTED_VERSION", ReviewAudience.TEAM, otherTeam);
        var notSubmitted = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(1));
        rows.readBy(notSubmitted.getReviewId(), team);
        var swept = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(2));
        rows.audience(swept.getReviewId(), "SUBMITTED_VERSION", ReviewAudience.TEAM, team);
        // As the sweep does: the review's members go first, because they restrict the result's delete.
        jdbc.sql(
                        "DELETE FROM review_item WHERE (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM result WHERE id=:id)")
                .param("id", swept.getId())
                .update();
        jdbc.sql("DELETE FROM result WHERE id = :id").param("id", swept.getId()).update();

        var candidates = reviews.findSubmittedTeamReviewsWithResults(ws, TeamReaders.parameter(Set.of(team)));

        assertThat(candidates)
                .extracting(ReviewRepository.SubmittedReviewRow::getId)
                .containsExactly(ofTeam.getReviewId());
        assertThat(reviews.findSubmittedTeamReviewsWithResults(ws, TeamReaders.parameter(Set.of())))
                .isEmpty();
    }

    private UUID feedbackOn(UUID review, Result basis) {
        UUID piece = feedbackRow(review, basis);
        bases.saveAndFlush(TextSource.builder()
                .id(UUID.randomUUID())
                .workspaceId(ws)
                .feedbackId(piece)
                .resultId(basis.getId())
                .developerId(Objects.requireNonNull(basis.getDeveloperId()))
                .ordinal(0)
                .build());
        return piece;
    }

    private UUID feedbackRow(UUID review, Result basis) {
        return feedback.saveAndFlush(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(ws)
                        .reviewId(review)
                        .itemKind("team.board")
                        .itemId(basis.getItemId())
                        .developerId(Objects.requireNonNull(basis.getDeveloperId()))
                        .destination(FeedbackDestination.ON_WORK)
                        .state(FeedbackState.WITHHELD)
                        .stopReason(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED)
                        .createdAt(basis.getRecordedAt())
                        .build())
                .getId();
    }
}
