package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks.Copy;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks.CopyState;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks.Kind;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks.OnWork;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks.State;
import de.tum.cit.aet.hephaestus.reviews.history.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class FeedbackOfChecksAdapterIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackOfChecks feedback;

    @Test
    void shouldShowOnlySharedReceiptsOnTheRequestedChecksAndHideUnavailableWords() {
        databaseTestUtils.cleanDatabase();
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var first = data.operationalCheck(scenario, CheckOutcome.NOT_MET, at);
        var other = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at);
        var personal = data.check(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at);
        data.commentAt(personal, at);
        data.commentAt(other, at);
        for (var review : List.of(first.getReviewId(), personal.getReviewId()))
            assertThat(feedback.forStaff(ws, review, QuoteAccess.CLOSED)).isEmpty();
        var reviews = List.of(first.getReviewId(), personal.getReviewId());
        var finding = data.commentAt(first, at);
        var shared = feedback.afterReviews(ws, reviews, false);
        var none = new FeedbackAfterReviewDTO(FeedbackAfterReviewDTO.Outcome.NO_FEEDBACK, null);
        assertThat(shared)
                .containsEntry(
                        first.getReviewId(), new FeedbackAfterReviewDTO(FeedbackAfterReviewDTO.Outcome.FEEDBACK, null))
                .containsEntry(personal.getReviewId(), none);
        var piece = onWork(ws, first.getReviewId());
        assertThat(piece.checkIds()).containsExactly(first.getId());
        assertThat(piece.state()).isEqualTo(State.DELIVERED);
        assertThat(piece.deliveredAt()).isEqualTo(at);
        assertThat(piece.text()).isNull();
        assertThat(piece.textHidden()).isTrue();
        assertThat(piece.copies()).containsExactly(new Copy(Kind.SUMMARY, CopyState.UNKNOWN, at, null));
        assertThat(feedback.forStaff(
                        data.inAnotherWorkspace(scenario).workspace().getId(), first.getReviewId(), QuoteAccess.CLOSED))
                .isEmpty();

        data.removeComment(first, finding);
        assertThat(feedback.afterReviews(ws, reviews, false)).containsEntry(first.getReviewId(), none);
        assertThat(onWork(ws, first.getReviewId()).copies())
                .containsExactly(new Copy(Kind.SUMMARY, CopyState.REMOVED, at, null));
    }

    private OnWork onWork(long ws, UUID review) {
        var pieces = feedback.forStaff(ws, review, QuoteAccess.CLOSED);
        assertThat(pieces).hasSize(1);
        return (OnWork) pieces.getFirst();
    }
}
