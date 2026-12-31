package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeControls;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultErasureCause;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.evidence.ArtifactsRetiring;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class RuntimeWithdrawalTest {
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewTermination termination = mock(ReviewTermination.class);
    private final ConversationContextLocks context = mock(ConversationContextLocks.class);
    private final PracticesPrivacyRepository rows = mock(PracticesPrivacyRepository.class);
    private final DerivedResultEraser results = mock(DerivedResultEraser.class);
    private final RuntimeControls controls = mock(RuntimeControls.class);
    private final RuntimeWithdrawal withdrawal =
            new RuntimeWithdrawal(reviews, termination, context, rows, results, Optional.of(controls));
    private final UUID manifest = UUID.randomUUID();
    private final UUID first = new UUID(0, 1);
    private final UUID last = new UUID(-1, 1);
    private final UUID result = UUID.randomUUID();
    private final Review active = review(first, manifest);
    private final Review other = review(last, UUID.randomUUID());

    private static Review review(UUID review, UUID capture) {
        return Review.builder()
                .workspaceId(7)
                .id(review)
                .status(ReviewStatus.RUNNING)
                .runtimeManifestId(capture)
                .runtimePin(JsonNodeFactory.instance.objectNode())
                .build();
    }

    private void retire(ArtifactsRetiring.Reason reason) {
        when(reviews.lockByIdAndWorkspaceId(first, 7)).thenReturn(Optional.of(active));
        when(reviews.lockByIdAndWorkspaceId(last, 7)).thenReturn(Optional.of(other));
        when(rows.runtimeResults(7, List.of(first))).thenReturn(List.of(result));
        withdrawal.retire(new ArtifactsRetiring(
                7,
                List.of(new ArtifactsRetiring.Link(last, manifest), new ArtifactsRetiring.Link(first, manifest)),
                reason));
    }

    @Test
    void shouldTakeFenceAndReviewLocksInDatabaseOrderBeforeDeletingOnlyTheWithdrawnManifest() {
        retire(ArtifactsRetiring.Reason.WITHDRAWN);
        var order = inOrder(context, reviews, termination, results, rows);
        order.verify(context).exclude(List.of(7L));
        order.verify(reviews).lockByIdAndWorkspaceId(first, 7);
        order.verify(reviews).lockByIdAndWorkspaceId(last, 7);
        order.verify(termination).cancel(7, first);
        order.verify(results).erase(7, List.of(result), ResultErasureCause.WITHDRAWAL);
        order.verify(rows).clearRuntimeClosures(7, List.of(first));
        order.verify(rows).deleteRuntimeEvents(7, List.of(first));
        verify(termination, never()).cancel(7, last);
        verify(controls).request(active, true);
        verify(controls, never()).request(other, true);
        assertThat(active.getRuntimePin()).isNull();
        assertThat(active.getRuntimeManifestId()).isNull();
        assertThat(other.getRuntimePin()).isNotNull();
    }

    @Test
    void shouldKeepHistoricalResultsOnNormalExpiryAndIgnoreRepeatedRetirement() {
        retire(ArtifactsRetiring.Reason.EXPIRED);
        retire(ArtifactsRetiring.Reason.EXPIRED);
        verifyNoInteractions(context, results);
        verify(rows).clearRuntimeClosures(7, List.of(first));
        verify(rows).deleteRuntimeEvents(7, List.of(first));
        verify(termination).cancel(7, first);
    }

    @Test
    void shouldStillEraseTheDerivedResultWhenAWithdrawnSourceHasAlreadyExpired() {
        active.end(ReviewStatus.COMPLETE, null, Instant.EPOCH);
        retire(ArtifactsRetiring.Reason.EXPIRED);
        assertThat(active.getRuntimePin()).isNull();
        assertThat(active.getRuntimeManifestId()).isEqualTo(manifest);
        retire(ArtifactsRetiring.Reason.WITHDRAWN);
        verify(results).erase(7, List.of(result), ResultErasureCause.WITHDRAWAL);
        assertThat(active.getRuntimeManifestId()).isNull();
    }

    @Test
    void shouldWithdrawOnlyTheMatchingHistoricalCopyAndNeverAnActiveManifest() {
        active.end(ReviewStatus.COMPLETE, null, Instant.EPOCH);
        active.setRuntimeManifestId(null);
        active.setRuntimePin(null);
        when(reviews.lockByIdAndWorkspaceId(first, 7)).thenReturn(Optional.of(active));
        when(reviews.lockByIdAndWorkspaceId(last, 7)).thenReturn(Optional.of(other));
        when(rows.historicalResults(7, first, manifest)).thenReturn(List.of(result));
        var old = List.of(
                new ArtifactsRetiring.Link(first, manifest, true), new ArtifactsRetiring.Link(last, manifest, true));
        withdrawal.retire(new ArtifactsRetiring(7, old, ArtifactsRetiring.Reason.EXPIRED));
        verifyNoInteractions(results);
        withdrawal.retire(new ArtifactsRetiring(7, old, ArtifactsRetiring.Reason.WITHDRAWN));
        verify(results).erase(7, List.of(result), ResultErasureCause.WITHDRAWAL);
        verify(rows, never()).historicalResults(7, last, manifest);
        assertThat(other.getRuntimePin()).isNotNull();
    }
}
