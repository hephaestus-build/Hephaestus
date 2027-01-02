package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings.RequesterAiRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class ReviewRequestRejectedTest extends BaseUnitTest {
    private static final String DETAIL = "The occasion kept no record of the work as it was.";
    private static final String NO_PRACTICE = "No practice can review this item.";

    @Test
    void shouldKeepTheSettledFailureAsCauseWithoutShowingItInTheProblemDetail() {
        var unavailable = new ItemCaptureException(
                ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE, "The occasion kept no record of the work: EXPIRED");

        var rejected = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                ReviewRefusal.OCCASION_EVIDENCE_UNAVAILABLE,
                ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE,
                unavailable);

        assertThat(rejected.getCause()).isSameAs(unavailable);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(rejected.getBody().getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());
        assertThat(rejected.getBody().getDetail()).isEqualTo(DETAIL);
        assertThat(rejected.getBody().getProperties())
                .containsExactlyEntriesOf(Map.of("label", ReviewRefusal.OCCASION_EVIDENCE_UNAVAILABLE.label()));
        assertThat(rejected.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
        assertThat(rejected.eventReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
    }

    @Test
    void shouldHaveNoCauseWhenTheRequestIsRejectedOnItsOwn() {
        var rejected = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                ReviewRefusal.OCCASION_EVIDENCE_UNAVAILABLE,
                ReviewRequestReason.NO_ACTIVE_PRACTICE);

        assertThat(rejected.getCause()).isNull();
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(rejected.getBody().getDetail()).isEqualTo(DETAIL);
        assertThat(rejected.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE);
        assertThat(new ReviewRequestRejected(ReviewRequestRejected.Reason.PRACTICES_CHANGED, DETAIL).getCause())
                .isNull();
    }

    /** A client branches on the type and the label code of every refusal, never on the detail text. */
    @ParameterizedTest
    @EnumSource(
            value = ReviewRequestRejected.Reason.class,
            names = {"ITEM_INELIGIBLE", "MEMBER_AI_DECLINED", "MEMBER_AI_NOT_CHOSEN"})
    void shouldNameTheRefusalOfEveryRequestThatAnswers422(ReviewRequestRejected.Reason reason) {
        var rejected = new ReviewRequestRejected(reason, ReviewRefusal.NO_PRACTICE);

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(rejected.getBody().getType()).isEqualTo(ProblemType.REVIEW_REFUSED.uri());
        assertThat(rejected.getBody().getProperties())
                .containsEntry("label", new LabelDTO("review.refused.no-practice", null, NO_PRACTICE));
        assertThat(rejected.getBody().getDetail()).isEqualTo(NO_PRACTICE);
        assertThatThrownBy(() -> new ReviewRequestRejected(reason, NO_PRACTICE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldKeepATypedRefusalOutOfEveryOtherStatus() {
        assertThatThrownBy(() -> new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.PRACTICES_CHANGED, ReviewRefusal.NO_PRACTICE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldNameWhereToResumeWhenTheBudgetIsSpentAndCarryNoRetryWindow() {
        var rejected = ReviewRequestRejected.budgetUnavailable();

        assertThat(rejected.reason()).isEqualTo(ReviewRequestRejected.Reason.BUDGET_UNAVAILABLE);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(rejected.getBody().getDetail())
                .isEqualTo("This workspace’s monthly AI budget does not allow another review now. A workspace admin"
                        + " can see why, and how to resume, under AI models → Usage and budget.");
        // A rate-limit 429 says when to try again; a spent budget is not a wait the client can count down.
        assertThat(rejected.getBody().getProperties()).isNullOrEmpty();
        assertThat(rejected.getHeaders().containsHeader(HttpHeaders.RETRY_AFTER))
                .isFalse();
    }

    /**
     * Only a choice that the person made is a refusal of AI. A retry cannot pass until the person chooses, so each
     * answer is 422 and no client retries it.
     */
    @ParameterizedTest
    @CsvSource({
        "NO_CHOICE,        MEMBER_AI_NOT_CHOSEN, NO_AI_CHOICE",
        "NO_AI,            MEMBER_AI_DECLINED,   OWN_AI_CHOICE",
        "NO_ALLOWED_MODEL, MEMBER_AI_DECLINED,   NO_ALLOWED_AI"
    })
    void shouldNameTheAiChoiceOnlyAfterThePersonChose(
            RequesterAiRefusal cause, ReviewRequestRejected.Reason reason, ReviewRefusal words) {
        var refusal = ReviewPlanner.requesterRefusal(cause);

        assertThat(refusal.reason()).isEqualTo(reason);
        assertThat(refusal.reason().transientReason()).isFalse();
        assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.valueOf(reason.name()));
        assertThat(refusal.getBody().getProperties()).containsEntry("label", words.label());
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "none",
            value = {
                "NO_CHOICE,        MEMBER_AI_NOT_CHOSEN, NO_AI_CHOICE",
                "NO_AI,            MEMBER_AI_DECLINED,   OWN_AI_CHOICE",
                "NO_ALLOWED_MODEL, MEMBER_AI_DECLINED,   OWN_AI_CHOICE",
                "none,             MEMBER_AI_DECLINED,   OWN_AI_CHOICE"
            })
    void shouldTellAMissingChoiceApartWhenThePersonAsksForTheirOwnWork(
            @Nullable RequesterAiRefusal cause, ReviewRequestReason reason, ReviewRefusal words) {
        var bindings = mock(ReviewModelBindings.class);
        when(bindings.requesterRefusal(1, 7)).thenReturn(Optional.ofNullable(cause));

        var refusal = ReviewPlanner.ownAiChoiceRefusal(bindings, 1, 7);

        assertThat(refusal.eventReason()).isEqualTo(reason);
        assertThat(refusal.getBody().getProperties())
                .containsEntry("withheldReason", reason.name())
                .containsEntry("label", words.label());
    }

    @Test
    void shouldLetAMissingModelBeRetried() {
        assertThat(new ReviewRequestRejected(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE, DETAIL).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE.transientReason())
                .isTrue();
    }
}
