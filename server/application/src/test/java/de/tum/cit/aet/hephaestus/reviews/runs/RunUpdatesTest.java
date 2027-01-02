package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Tag("unit")
class RunUpdatesTest {
    private final UUID run = UUID.randomUUID();
    private final RunHistory.Reader reader = RunHistory.Reader.of(9, PersonActFixture.self(8), false, () -> true);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final RunReaders readers = mock(RunReaders.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewTargetRepository targets = mock(ReviewTargetRepository.class);
    private final ReviewWorkflows workflows = mock(ReviewWorkflows.class);
    private final Review review = mock(Review.class);
    private final RunUpdates updates = new RunUpdates(transactions, readers, runs, targets, workflows);

    @BeforeEach
    void prepare() {
        when(transactions.writeOfWorkspace(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(review.getId()).thenReturn(UUID.randomUUID());
        when(review.getStatus()).thenReturn(ReviewStatus.RUNNING);
        when(readers.require(reader, run)).thenReturn(review);
        when(readers.availability(reader, run, review)).thenReturn("available");
        when(targets.findByWorkspaceIdAndReviewIdOrderById(anyLong(), any())).thenReturn(List.of());
        when(runs.findByWorkspaceIdAndRunId(9, run))
                .thenReturn(Optional.of(new ReviewRun(
                        9,
                        UUID.randomUUID(),
                        RuntimeProtocol.object(),
                        RuntimeProtocol.object(),
                        null,
                        Instant.EPOCH)));
    }

    @Test
    void shouldNotFollowARunWhoseWorkThePersonCannotOpenNow() {
        doThrow(RunReaders.missing()).when(readers).requireOpen(reader, run);
        assertThatThrownBy(() -> updates.subscribe(reader, run)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(runs);
    }

    @Test
    void shouldEndTheLiveReadWhenThePersonLosesTheWork() {
        doNothing().doThrow(RunReaders.missing()).when(readers).requireOpen(reader, run);
        var stream = updates.subscribe(reader, run, Duration.ofMillis(10));
        Awaitility.await()
                .untilAsserted(() -> assertThatThrownBy(
                                () -> stream.send(SseEmitter.event().comment("open")))
                        .isInstanceOf(IllegalStateException.class));
    }
}
