package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.integration.core.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class ReviewRequestRejectedTest extends BaseUnitTest {
    private static final String DETAIL = "The occasion kept no record of the work as it was.";

    @Test
    void shouldKeepTheSettledFailureAsCauseWithoutShowingItInTheProblemDetail() {
        var unavailable = new ItemCaptureException(
                ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE, "The occasion kept no record of the work: EXPIRED");

        var rejected = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                DETAIL,
                ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE,
                unavailable);

        assertThat(rejected.getCause()).isSameAs(unavailable);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(rejected.getBody().getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());
        assertThat(rejected.getBody().getDetail()).isEqualTo(DETAIL);
        assertThat(rejected.getBody().getProperties()).isNullOrEmpty();
        assertThat(rejected.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
        assertThat(rejected.eventReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
    }

    @Test
    void shouldHaveNoCauseWhenTheRequestIsRejectedOnItsOwn() {
        var rejected = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE, DETAIL, ReviewRequestReason.NO_ACTIVE_PRACTICE);

        assertThat(rejected.getCause()).isNull();
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(rejected.getBody().getDetail()).isEqualTo(DETAIL);
        assertThat(rejected.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE);
        assertThat(new ReviewRequestRejected(ReviewRequestRejected.Reason.SCAN_ACTIVE, DETAIL).getCause())
                .isNull();
    }

    @Test
    void shouldNameWhereToResumeWhenTheBudgetIsSpentAndCarryNoRetryWindow() {
        var rejected = ReviewRequestRejected.budgetUnavailable();

        assertThat(rejected.reason()).isEqualTo(ReviewRequestRejected.Reason.BUDGET_UNAVAILABLE);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(rejected.getBody().getDetail())
                .isEqualTo("This workspace’s monthly AI budget does not allow another review now. A workspace admin"
                        + " can see why, and how to resume, under AI usage.");
        // A rate-limit 429 says when to try again; a spent budget is not a wait the client can count down.
        assertThat(rejected.getBody().getProperties()).isNullOrEmpty();
        assertThat(rejected.getHeaders().containsHeader(HttpHeaders.RETRY_AFTER))
                .isFalse();
    }

    /** A retry cannot pass until the person chooses, so the refusal is 422 and no client retries it. */
    @Test
    void shouldAnswerARefusalForAnAiChoiceWith422AndNoRetry() {
        var refusal = ReviewPlanner.aiChoiceRefusal(request(ReviewOrigin.REQUEST, 7L), List.of(7L));

        assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.MEMBER_AI_DECLINED);
        assertThat(refusal.reason().transientReason()).isFalse();
        assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.MEMBER_AI_DECLINED);
        assertThat(refusal.getBody().getProperties())
                .containsEntry("withheldReason", ReviewRequestReason.MEMBER_AI_DECLINED.name());
        assertThat(new ReviewRequestRejected(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE, DETAIL).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE.transientReason())
                .isTrue();
    }

    /** ADR 0125 decision 4: only the person reads that their AI choice is the cause. */
    @Test
    void shouldTellOnlyThePersonThatTheirAiChoiceIsTheCause() {
        var own = ReviewPlanner.aiChoiceRefusal(request(ReviewOrigin.REQUEST, 7L), List.of(7L));
        assertThat(own.getBody().getDetail()).contains("your AI choice");

        for (var developers : List.of(List.<@Nullable Long>of(8L), List.<@Nullable Long>of(7L, 8L))) {
            var other = ReviewPlanner.aiChoiceRefusal(request(ReviewOrigin.REQUEST, 7L), developers);
            assertThat(other.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(other.getBody().getDetail()).isEqualTo("No practice can review this item.");
            assertThat(other.getBody().getProperties()).isNullOrEmpty();
        }

        var trial = ReviewPlanner.aiChoiceRefusal(request(ReviewOrigin.TRIAL, 7L), List.of(8L));
        assertThat(trial.getBody().getDetail())
                .isEqualTo("Hephaestus cannot try this practice on this work now.");
        assertThat(trial.getBody().getProperties())
                .containsExactlyEntriesOf(Map.of("withheldReason", ReviewWithholdings.ROLE_UNAVAILABLE));
    }

    private static ReviewRequest request(ReviewOrigin origin, long requester) {
        return ReviewRequest.builder()
                .workspaceId(1)
                .itemId(2)
                .kind(ReviewKind.ITEM)
                .origin(origin)
                .requestedById(requester)
                .practiceIds(List.of())
                .build();
    }
}
