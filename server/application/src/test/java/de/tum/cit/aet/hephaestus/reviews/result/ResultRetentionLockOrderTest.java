package de.tum.cit.aet.hephaestus.reviews.result;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeTrialProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Retention chooses the results it deletes only under FOR UPDATE. The JPA write lock (FOR NO KEY UPDATE) lets a new
 * feedback citation in after that choice.
 */
class ResultRetentionLockOrderTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;

    @Test
    void shouldLockTheCandidatesForUpdateBeforeChoosingTheSetThatItDeletes() {
        var reviews = mock(ReviewRepository.class);
        var results = mock(ResultRepository.class);
        var problems = mock(ProblemRepository.class);
        var items = mock(ItemIndexService.class);
        var privateCalls = mock(PrivateFeedbackCalls.class);
        UUID candidate = UUID.randomUUID();
        UUID review = UUID.randomUUID();
        var result = mock(Result.class);
        when(result.getReviewId()).thenReturn(review);
        when(result.getItemId()).thenReturn(11L);
        when(results.expiredUnreferencedIds(eq(WORKSPACE), any(), anyInt())).thenReturn(List.of(candidate));
        when(results.findByWorkspaceIdAndIdIn(WORKSPACE, List.of(candidate))).thenReturn(List.of(result));
        when(reviews.lockByIdAndWorkspaceId(review, WORKSPACE)).thenReturn(Optional.of(mock(Review.class)));
        when(results.lockInIdOrder(eq(WORKSPACE), any())).thenReturn(List.of(candidate));
        when(results.withoutFeedbackBasis(eq(WORKSPACE), any())).thenReturn(List.of(candidate));
        var service = new ResultRetentionService(
                reviews,
                results,
                problems,
                items,
                mock(FeedbackErasure.class),
                privateCalls,
                new FeedbackRetentionProperties(Duration.ofDays(400)),
                new PracticeTrialProperties(Duration.ofDays(30), 1),
                mock(PlatformTransactionManager.class),
                Clock.systemUTC());

        service.purgeWorkspace(WORKSPACE, Instant.now());

        var order = inOrder(reviews, items, results, privateCalls);
        order.verify(reviews).lockByIdAndWorkspaceId(review, WORKSPACE);
        order.verify(items).lock(WORKSPACE, 11L);
        order.verify(results).lockInIdOrder(eq(WORKSPACE), any());
        order.verify(results).withoutFeedbackBasis(eq(WORKSPACE), any());
        order.verify(privateCalls).clearEarlierResults(WORKSPACE, List.of(candidate));
        order.verify(results).deleteWithoutFeedbackBasis(eq(WORKSPACE), any());
    }
}
