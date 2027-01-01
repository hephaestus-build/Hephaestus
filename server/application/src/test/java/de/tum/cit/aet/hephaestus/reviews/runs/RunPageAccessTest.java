package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RunPageAccessTest {
    private final UUID id = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final UUID targetId = UUID.randomUUID();
    private final RunHistory.Reader reader = RunHistory.Reader.of(9, PersonActFixture.self(8), id, () -> false);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final RunReaders readers = mock(RunReaders.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewTargetRepository targets = mock(ReviewTargetRepository.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewTermination termination = mock(ReviewTermination.class);
    private final RuntimePackages packages = mock(RuntimePackages.class);
    private final ReviewRequestService requests = mock(ReviewRequestService.class);
    private final RunPageAccess pages =
            new RunPageAccess(readers, transactions, runs, targets, reviews, termination, packages, requests);
    private final ReviewTarget target = mock(ReviewTarget.class);

    @BeforeEach
    void prepare() {
        when(transactions.writeOfWorkspace(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        var review = mock(Review.class);
        when(review.getId()).thenReturn(id);
        when(reviews.lockByIdAndWorkspaceId(id, 9)).thenReturn(Optional.of(review));
        when(readers.require(reader, run)).thenReturn(review);
        when(target.getId()).thenReturn(targetId);
        when(target.getRunId()).thenReturn(run);
        when(target.getRole()).thenReturn("AUTHOR");
        when(target.getPerson()).thenReturn(8L);
        when(target.getClosedAt()).thenReturn(Instant.EPOCH);
        when(target.getItemId()).thenReturn(15L);
        when(target.getPracticeId()).thenReturn(17L);
        when(targets.findByWorkspaceIdAndReviewIdOrderById(9, id)).thenReturn(List.of(target));
    }

    @Test
    void rejectsAnotherPersonsTargetAndAStopThatWouldAffectAnotherRun() {
        when(target.getPerson()).thenReturn(7L);
        assertThatThrownBy(() -> pages.again(reader, run, targetId)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> pages.stop(reader, run)).isInstanceOf(EntityNotFoundException.class);
        when(target.getPerson()).thenReturn(8L);
        var other = mock(ReviewTarget.class);
        when(other.getPerson()).thenReturn(7L);
        when(targets.findByWorkspaceIdAndReviewIdOrderById(9, id)).thenReturn(List.of(target, other));
        assertThatThrownBy(() -> pages.stop(reader, run)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(termination, requests);
    }

    @Test
    void neverLoadsThePackageAfterLossOfAccess() {
        when(readers.require(reader, run)).thenThrow(new EntityNotFoundException("Run", "unavailable"));
        assertThatThrownBy(() -> pages.page(reader, run)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(runs, packages);
    }

    @Test
    void neverLoadsThePackageForAPersonWhoCannotOpenTheWorkNow() {
        doThrow(new EntityNotFoundException("Run", "unavailable")).when(readers).requireOpen(reader, run);
        assertThatThrownBy(() -> pages.page(reader, run)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(runs, packages);
    }

    @Test
    void usesTheSameAdmissionKeyForRetriesAndRefusesAnOpenTarget() {
        pages.again(reader, run, targetId);
        pages.again(reader, run, targetId);
        when(target.getClosedAt()).thenReturn(null);
        assertThatThrownBy(() -> pages.again(reader, run, targetId)).isInstanceOf(EntityNotFoundException.class);
        verify(requests, times(2)).again(9, 15, 8, 17, targetId);
        pages.stop(reader, run);
        verify(termination).cancel(9, id);
    }

    @Test
    void onlyExposesNamesAndStructureEvenInsideBranches() {
        var graph = RuntimeProtocol.object().put("name", "Test").put("source", "secret");
        graph.putArray("inputs").add("secret");
        graph.putArray("sequence")
                .addObject()
                .put("kind", "branch")
                .put("label", "Choose")
                .putArray("otherwise")
                .addObject()
                .put("id", "read")
                .put("label", "Read")
                .put("kind", "read")
                .put("line", 12)
                .put("role", "secret");
        var outline = RunPageAccess.outline(graph);
        assertThat(outline.at("/sequence/0/otherwise/0/label").asString()).isEqualTo("Read");
        assertThat(outline.toString()).doesNotContain("secret", "line", "inputs", "source");
    }
}
