package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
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
    private JdbcClient jdbc;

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
    private Result open;
    private Result ofBoard;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        developer = Objects.requireNonNull(scenario.account().getId());
        rows = new BoardReviewRows(jdbc);
        open = data.result(scenario, ResultOutcome.NOT_MET, AT);
        ofBoard = data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT);
        rows.asBoardReview(ofBoard.getReviewId());
    }

    /** Feedback of an earlier release can be stored as private, and it stays off every shared page. */
    @Test
    void shouldShowOnASharedPageNeitherPrivateFeedbackNorACopyInAConversation() {
        UUID shown = rows.feedback(open.getReviewId(), open, "ON_WORK", "READY", null, false);
        UUID said = rows.feedback(open.getReviewId(), open, "CONVERSATION", "READY", null, false);
        UUID kept = rows.feedback(open.getReviewId(), open, "ON_WORK", "READY", null, false);
        jdbc.sql("UPDATE feedback SET audience = 'PRIVATE' WHERE id = :id")
                .param("id", kept)
                .update();

        assertThat(feedback.findReadableIds(workspace, List.of(shown, said, kept)))
                .containsExactly(shown);
    }

    @Test
    void shouldTakeTheAudienceFromTheReviewAndNotFromTheWriter() {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO feedback(id, workspace_id, review_id, person_account_id, destination, state, audience,"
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
    void shouldRefuseFeedbackForOnePersonFromABoardReviewOrFromItsResult() {
        assertRefused(() -> page(ofBoard));
        assertRefused(() -> rows.feedback(open.getReviewId(), ofBoard, "PRACTICE_PAGE", "READY", null, false));
    }

    @Test
    void shouldKeepWithEachSourceThePracticeAndTheReviewOfItsResult() {
        rows.feedback(open.getReviewId(), open, "PRACTICE_PAGE", "READY", null, false);

        assertThat(source(open))
                .extracting(TextSource::getPracticeId, TextSource::getReviewId, TextSource::getReviewAudience)
                .containsExactly(open.getPracticeId(), open.getReviewId(), ReviewAudience.PERSONAL);
    }

    @Test
    void shouldTakeTheFactsOfASourceFromItsResultAndNotFromTheWriter() {
        UUID id = rows.feedback(open.getReviewId(), open, "PRACTICE_PAGE", "READY", null, false);
        var operational = data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT);

        jdbc.sql("UPDATE text_source SET result_id = :result, review_audience = 'PERSONAL' WHERE feedback_id = :id")
                .param("result", operational.getId())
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

    private TextSource source(Result result) {
        return sources.findByWorkspaceIdAndResultId(workspace, result.getId()).getFirst();
    }

    private Feedback page(Result result) {
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace)
                .reviewId(result.getReviewId())
                .developerId(developer)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.READY)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .build());
    }
}
