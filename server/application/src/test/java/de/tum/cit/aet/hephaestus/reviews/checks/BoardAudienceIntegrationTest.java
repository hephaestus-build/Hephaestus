package de.tum.cit.aet.hephaestus.reviews.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each form of {@link BoardAudience} leaves out exactly the content of a board review. */
class BoardAudienceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private CheckRepository checks;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlReadMeasurement reads;

    private Scenario scm;
    private long ws;
    private ReviewCheck personal;
    private ReviewCheck operational;
    private ReviewCheck ofBoard;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        var rows = new BoardReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        personal = data.check(scm, CheckOutcome.NOT_MET, at);
        operational = data.check(data.onOtherWork(scm), CheckOutcome.NOT_MET, at.plusSeconds(1));
        rows.audience(operational.getReviewId(), ReviewAudience.OPERATIONAL);
        var board = data.onOtherWork(scm, new ItemKind("design.board"), BoardRows.board(ws));
        ofBoard = data.check(board, CheckOutcome.NOT_MET, at.plusSeconds(2));
        rows.asBoardReview(ofBoard.getReviewId());
    }

    @Test
    void shouldDropOnlyTheReviewRowOfABoardReview() {
        var shown = fixtureRows
                .sql("SELECT q.id FROM review q WHERE q.workspace_id = :ws AND " + BoardAudience.REVIEW_Q)
                .param("ws", ws)
                .query(UUID.class)
                .list();
        assertThat(shown)
                .contains(personal.getReviewId(), operational.getReviewId())
                .doesNotContain(ofBoard.getReviewId());
        assertThat(BoardReviews.shown(reviews.findById(ofBoard.getReviewId()).orElseThrow()))
                .isFalse();
        assertThat(BoardReviews.shown(reviews.findById(personal.getReviewId()).orElseThrow()))
                .isTrue();
        assertThat(BoardReviews.shown(
                        reviews.findById(operational.getReviewId()).orElseThrow()))
                .isTrue();
    }

    @Test
    void shouldDropTheResultsOfABoardReview() {
        var sql = fixtureRows
                .sql("SELECT r.id FROM review_check r WHERE r.workspace_id = :ws AND " + BoardAudience.CHECK)
                .param("ws", ws)
                .query(UUID.class)
                .list();

        assertThat(sql).containsExactlyInAnyOrder(personal.getId(), operational.getId());
        assertThat(checks.findShown(ofBoard.getId(), ws)).isEmpty();
        assertThat(checks.findShown(personal.getId(), ws)).isPresent();
    }

    @Test
    void shouldReadEachFragmentThroughAnIndex() {
        long developer = Objects.requireNonNull(personal.getAboutAccountId());
        var standings = reads.measure(() -> checks.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false));
        var cohort = reads.measure(() -> checks.developersSince(ws, Instant.EPOCH));

        assertThat(standings.value())
                .extracting(row -> row.id())
                .contains(personal.getId())
                .doesNotContain(ofBoard.getId());
        assertThat(cohort.sql()).isNotEmpty();
        assertThat(plans.fullScans(standings.sql())).isEmpty();
        assertThat(plans.fullScans(cohort.sql())).isEmpty();
        assertThat(plans.fullScans(List.of(
                        "SELECT r.id FROM review_check r WHERE r.workspace_id = ? AND r.id = ? AND "
                                + BoardAudience.CHECK,
                        "SELECT f.id FROM feedback f WHERE f.workspace_id = ? AND f.id = ? AND "
                                + BoardAudience.FEEDBACK_READABLE)))
                .isEmpty();
    }
}
