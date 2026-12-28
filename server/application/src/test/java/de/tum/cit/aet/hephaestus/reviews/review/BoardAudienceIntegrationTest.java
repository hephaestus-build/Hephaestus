package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Each form of {@link BoardAudience} leaves out exactly the content of a board review. */
class BoardAudienceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ResultRepository results;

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
    private Result personal;
    private Result operational;
    private Result ofBoard;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        var rows = new BoardReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        personal = data.result(scm, ResultOutcome.NOT_MET, at);
        operational = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(1));
        rows.audience(operational.getReviewId(), ReviewAudience.OPERATIONAL);
        var board = data.onOtherWork(scm, new ItemKind("design.board"), BoardRows.board(ws));
        ofBoard = data.result(board, ResultOutcome.NOT_MET, at.plusSeconds(2));
        rows.asBoardReview(ofBoard.getReviewId());
    }

    @Test
    void shouldDropOnlyTheReviewRowOfABoardReview() {
        var shown = jdbc.sql("SELECT q.id FROM review q WHERE q.workspace_id = :ws AND " + BoardAudience.REVIEW_Q)
                .param("ws", ws)
                .query(UUID.class)
                .list();
        assertThat(shown)
                .contains(personal.getReviewId(), operational.getReviewId())
                .doesNotContain(ofBoard.getReviewId());
        assertThat(BoardAudience.shown(reviews.findById(ofBoard.getReviewId()).orElseThrow()))
                .isFalse();
        assertThat(BoardAudience.shown(reviews.findById(personal.getReviewId()).orElseThrow()))
                .isTrue();
        assertThat(BoardAudience.shown(
                        reviews.findById(operational.getReviewId()).orElseThrow()))
                .isTrue();
    }

    @Test
    void shouldDropTheResultsOfABoardReviewInSqlAndJpql() {
        var sql = jdbc.sql("SELECT r.id FROM result r WHERE r.workspace_id = :ws AND " + BoardAudience.RESULT)
                .param("ws", ws)
                .query(UUID.class)
                .list();
        var jpql = transactions.execute(status -> Objects.requireNonNull(entities)
                .createQuery(
                        "SELECT r.id FROM Result r WHERE r.workspaceId = :ws AND " + BoardAudience.JPQL_RESULT,
                        UUID.class)
                .setParameter("ws", ws)
                .getResultList());

        assertThat(sql).containsExactlyInAnyOrder(personal.getId(), operational.getId());
        assertThat(jpql).containsExactlyInAnyOrder(personal.getId(), operational.getId());
        assertThat(results.findShown(ofBoard.getId(), ws)).isEmpty();
        assertThat(results.findShown(personal.getId(), ws)).isPresent();
    }

    @Test
    void shouldReadEachFragmentThroughAnIndex() {
        long developer = Objects.requireNonNull(personal.getDeveloperId());
        var standings = reads.measure(() -> results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false));
        var cohort = reads.measure(() -> results.developersSince(ws, Instant.EPOCH));

        assertThat(standings.value())
                .extracting(row -> row.id())
                .contains(personal.getId())
                .doesNotContain(ofBoard.getId());
        assertThat(cohort.sql()).isNotEmpty();
        assertThat(plans.fullScans(standings.sql())).isEmpty();
        assertThat(plans.fullScans(cohort.sql())).isEmpty();
        assertThat(plans.fullScans(List.of(
                        "SELECT r.id FROM result r WHERE r.workspace_id = ? AND r.id = ? AND " + BoardAudience.RESULT,
                        "SELECT f.id FROM feedback f WHERE f.workspace_id = ? AND f.id = ? AND "
                                + BoardAudience.FEEDBACK_READABLE)))
                .isEmpty();
    }
}
