package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The database stores with feedback, and with each of its sources, the facts of Reviews that decide who reads it. */
class FeedbackAudienceIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-11-01T10:00:00Z");

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackBasisRepository sources;

    private ReviewIntegrationData.Scenario scenario;
    private BoardReviewRows rows;
    private long workspace;
    private long developer;
    private ReviewCheck open;
    private ReviewCheck ofBoard;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        developer = Objects.requireNonNull(scenario.account().getId());
        rows = new BoardReviewRows(jdbc);
        open = data.check(scenario, CheckOutcome.NOT_MET, AT);
        ofBoard = data.check(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT);
        rows.asBoardReview(ofBoard.getReviewId());
    }

    /** Feedback of an earlier release can be stored as private, and it stays off every shared page. */
    @Test
    void shouldShowOnASharedPageNeitherPrivateFeedbackNorACopyInAConversation() {
        UUID shown = rows.feedback(open.getReviewId(), open, "ON_WORK", "READY", null, false);
        UUID said = rows.feedback(open.getReviewId(), open, "CONVERSATION", "READY", null, false);
        UUID kept = rows.feedback(open.getReviewId(), open, "ON_WORK", "READY", null, false);
        fixtureRows
                .sql("UPDATE feedback SET audience = 'PRIVATE' WHERE id = :id")
                .param("id", kept)
                .update();

        assertThat(feedback.findReadableIds(workspace, List.of(shown, said, kept)))
                .containsExactly(shown);
    }

    @Test
    void shouldTakeTheAudienceFromTheReviewAndNotFromTheWriter() {
        UUID id = UUID.randomUUID();
        fixtureRows
                .sql(
                        "INSERT INTO feedback(id, workspace_id, review_id, person_account_id, destination, state, audience,"
                                + " reviewed_item_id) VALUES (:id, :ws, :review, :person, 'PRACTICE_PAGE', 'READY',"
                                + " 'PRIVATE', :item)")
                .param("id", id)
                .param("ws", workspace)
                .param("review", open.getReviewId())
                .param("person", developer)
                .param("item", ofBoard.getItemId())
                .update();

        var stored = feedback.findById(id).orElseThrow();
        assertThat(stored.getAudience()).isEqualTo(FeedbackAudience.OPEN);
        assertThat(stored.getReviewedItemId()).isEqualTo(open.getItemId());
    }

    /** What a board review says is board feedback, which only the board's members read. */
    @Test
    void shouldRefuseFeedbackForOnePersonFromABoardReviewOrFromItsCheck() {
        assertRefused(() -> page(ofBoard));
        assertRefused(() -> rows.feedback(open.getReviewId(), ofBoard, "PRACTICE_PAGE", "READY", null, false));
    }

    @Test
    void shouldKeepWithEachSourceThePracticeAndTheReviewOfItsCheck() {
        rows.feedback(open.getReviewId(), open, "PRACTICE_PAGE", "READY", null, false);

        assertThat(source(open))
                .extracting(TextSource::getPracticeId, TextSource::getReviewId, TextSource::getReviewAudience)
                .containsExactly(open.getPracticeId(), open.getReviewId(), ReviewAudience.PERSONAL);
    }

    @Test
    void shouldTakeTheFactsOfASourceFromItsResultAndNotFromTheWriter() {
        UUID id = rows.feedback(open.getReviewId(), open, "PRACTICE_PAGE", "READY", null, false);
        var operational = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT);

        fixtureRows
                .sql("UPDATE text_source SET check_id = :check, review_audience = 'PERSONAL' WHERE feedback_id = :id")
                .param("check", operational.getId())
                .param("id", id)
                .update();

        assertThat(source(operational))
                .extracting(TextSource::getReviewId, TextSource::getReviewAudience)
                .containsExactly(operational.getReviewId(), ReviewAudience.OPERATIONAL);
    }

    private static void assertRefused(ThrowingCallable write) {
        assertThatThrownBy(write)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("23514"));
    }

    private TextSource source(ReviewCheck check) {
        return sources.findByWorkspaceIdAndCheckId(workspace, check.getId()).getFirst();
    }

    private Feedback page(ReviewCheck check) {
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace)
                .reviewId(check.getReviewId())
                .developerId(developer)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.READY)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .build());
    }
}
