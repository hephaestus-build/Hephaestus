package de.tum.cit.aet.hephaestus.reviews.checks;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.SentFeedback;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Retention chooses the checks it deletes only under FOR UPDATE. The JPA write lock (FOR NO KEY UPDATE) lets a new
 * feedback citation in after that choice.
 */
class CheckRetentionLockOrderTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;

    @Test
    void shouldLockTheCandidatesForUpdateBeforeChoosingTheSetThatItDeletes() {
        var reviews = mock(ReviewRepository.class);
        var checks = mock(CheckRepository.class);
        var problems = mock(ProblemRepository.class);
        var items = mock(ItemIndexService.class);
        UUID candidate = UUID.randomUUID();
        UUID review = UUID.randomUUID();
        var check = mock(ReviewCheck.class);
        when(check.getReviewId()).thenReturn(review);
        when(check.getItemId()).thenReturn(11L);
        when(checks.expiredIds(eq(WORKSPACE), any(), any(), anyInt())).thenReturn(List.of(candidate));
        when(checks.findByWorkspaceIdAndIdIn(WORKSPACE, List.of(candidate))).thenReturn(List.of(check));
        when(reviews.lockByIdAndWorkspaceId(review, WORKSPACE)).thenReturn(Optional.of(mock(Review.class)));
        when(checks.lockInIdOrder(eq(WORKSPACE), any())).thenReturn(List.of(candidate));
        when(checks.stillExpired(eq(WORKSPACE), any(), any(), any())).thenReturn(List.of(candidate));
        var erasure = mock(FeedbackErasure.class);
        var service = new CheckRetentionService(
                mock(Workspaces.class),
                reviews,
                checks,
                problems,
                mock(CriterionChecks.class),
                mock(SentFeedback.class),
                items,
                erasure,
                mock(OwnerScope.class),
                new Retention(24),
                mock(PlatformTransactionManager.class),
                Clock.systemUTC());

        service.purgeWorkspace(WORKSPACE, Instant.now());

        var order = inOrder(reviews, items, checks, erasure);
        order.verify(erasure).deleteExpiredRecords(eq(WORKSPACE), any());
        order.verify(reviews).lockByIdAndWorkspaceId(review, WORKSPACE);
        order.verify(items).lock(WORKSPACE, 11L);
        order.verify(checks).lockInIdOrder(eq(WORKSPACE), any());
        order.verify(erasure).holdPlans(eq(WORKSPACE), any());
        order.verify(checks).stillExpired(eq(WORKSPACE), any(), any(), any());
        order.verify(checks).deleteExpired(eq(WORKSPACE), any());
    }
}
