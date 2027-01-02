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
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.RuntimePackages;
import java.time.Instant;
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
    private final RunHistory.Reader reader = RunHistory.Reader.of(9, PersonActFixture.self(8), true, () -> false);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final RunReaders readers = mock(RunReaders.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewTermination termination = mock(ReviewTermination.class);
    private final RuntimePackages packages = mock(RuntimePackages.class);
    private final ReviewRequestService requests = mock(ReviewRequestService.class);
    private final RunPageAccess pages =
            new RunPageAccess(readers, transactions, runs, reviews, termination, packages, requests);
    private final Review review = mock(Review.class);
    private final ReviewRun row = mock(ReviewRun.class);

    @BeforeEach
    void prepare() {
        when(transactions.writeOfWorkspace(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(review.getId()).thenReturn(id);
        when(reviews.lockByIdAndWorkspaceId(id, 9)).thenReturn(Optional.of(review));
        when(readers.require(reader, run)).thenReturn(review);
        when(review.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        when(runs.review(9, run)).thenReturn(Optional.of(id));
        when(review.getItemId()).thenReturn(15L);
        when(review.getKind()).thenReturn(ReviewKind.ITEM);
        when(readers.isAlone(review, 8)).thenReturn(true);
        when(runs.isAuthor(9, id, 8)).thenReturn(true);
        when(row.getEndedAt()).thenReturn(Instant.EPOCH);
        when(row.getVersion()).thenReturn(RuntimeProtocol.object().put("workflow", "tests"));
        when(runs.findByWorkspaceIdAndRunId(9, run)).thenReturn(Optional.of(row));
    }

    @Test
    void shouldStopOnlyAReviewOfTheReadersOwnWorkAlone() {
        when(readers.isAlone(review, 8)).thenReturn(false);
        assertThatThrownBy(() -> pages.stop(reader, run)).isInstanceOf(EntityNotFoundException.class);
        when(readers.isAlone(review, 8)).thenReturn(true);
        when(runs.isAuthor(9, id, 8)).thenReturn(false);
        assertThatThrownBy(() -> pages.stop(reader, run)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(termination);

        when(runs.isAuthor(9, id, 8)).thenReturn(true);
        pages.stop(reader, run);
        verify(termination).cancel(9, id);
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
    void usesTheSameAdmissionKeyForRetriesAndRefusesAnOpenRunAndATrial() {
        pages.again(reader, run);
        pages.again(reader, run);
        verify(requests, times(2)).again(9, 15, 8, "tests", run);

        when(row.getEndedAt()).thenReturn(null);
        assertThatThrownBy(() -> pages.again(reader, run)).isInstanceOf(EntityNotFoundException.class);
        when(row.getEndedAt()).thenReturn(Instant.EPOCH);
        when(review.getKind()).thenReturn(ReviewKind.TRIAL);
        assertThatThrownBy(() -> pages.again(reader, run)).isInstanceOf(EntityNotFoundException.class);
        verifyNoMoreInteractions(requests);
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
