package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * A repair takes its locks in the order of an eraser of its results ({@code DerivedResultEraser}): the review, then
 * the cited results' keys, then the feedback. In another order, a repair and an erasure each hold what the other waits
 * for.
 */
@Tag("unit")
class FeedbackRepairLockOrderTest {
    private static final long WORKSPACE = 7L;

    @Test
    void shouldLockTheReviewAndShareTheCitedResultKeysBeforeTheFeedback() {
        var feedback = mock(FeedbackRepository.class);
        var reviews = mock(ReviewRepository.class);
        var results = mock(ResultRepository.class);
        var repairs = new FeedbackRepairService(
                feedback,
                mock(FeedbackCopyRepository.class),
                mock(FeedbackPreparationStore.class),
                mock(FeedbackVisibilityService.class),
                mock(FeedbackSendQueue.class),
                JsonMapper.builder().build(),
                mock(FeedbackDeliveryPolicy.class),
                reviews,
                results,
                mock(FeedbackReadbackRepeats.class),
                mock(FeedbackCopiedIdentities.class));
        UUID review = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var proposal = new FeedbackDraft(
                UUID.randomUUID(),
                WORKSPACE,
                review,
                3L,
                11L,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                null,
                "Review this.",
                List.of(new FeedbackBasisInput(first, null, 0), new FeedbackBasisInput(second, null, 1)),
                List.of(),
                Map.of(),
                null,
                null);
        // The test ends at the feedback lock: the order of the locks before it is what it checks.
        var stop = new IllegalStateException("The feedback lock ends the test");
        when(feedback.lockAllByIdInAndWorkspaceId(anyCollection(), eq(WORKSPACE)))
                .thenThrow(stop);

        assertThatThrownBy(() -> repairs.prepare(proposal, UUID.randomUUID(), "draft"))
                .isSameAs(stop);

        var order = inOrder(reviews, results, feedback);
        order.verify(reviews).lockByIdAndWorkspaceId(review, WORKSPACE);
        order.verify(results).shareKeysInIdOrder(eq(WORKSPACE), aryEq(new UUID[] {first, second}));
        order.verify(feedback).lockAllByIdInAndWorkspaceId(anyCollection(), eq(WORKSPACE));
    }
}
