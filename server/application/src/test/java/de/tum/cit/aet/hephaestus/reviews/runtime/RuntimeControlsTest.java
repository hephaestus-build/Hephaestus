package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.aimodels.runtime.WorkspaceTextErasures;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardTextRun;
import de.tum.cit.aet.hephaestus.work.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class RuntimeControlsTest {
    private final RuntimeClient client = mock(RuntimeClient.class);
    private final StepDetails details = mock(StepDetails.class);
    private final ReviewRequestTransactions tx = mock(ReviewRequestTransactions.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final RuntimeControls controls = new RuntimeControls(tx, reviews, runs, client, details, events);
    private final Review review = Review.builder()
            .workspaceId(5)
            .id(UUID.randomUUID())
            .audience(ReviewAudience.PERSONAL)
            .requestedById(13L)
            .build();
    private final ReviewRun run =
            new ReviewRun(5, review.getId(), RuntimeProtocol.object(), RuntimeProtocol.object(), null, Instant.EPOCH);

    private RuntimeControls.Command command(boolean erase) {
        when(tx.writeOfWorkspace(eq(5L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.findByWorkspaceIdAndReviewId(5, review.getId())).thenReturn(List.of(run));
        when(runs.review(5, run.getRunId())).thenReturn(Optional.of(review.getId()));
        when(reviews.findByIdAndWorkspaceId(review.getId(), 5)).thenReturn(Optional.of(review));
        var expected = new RuntimeControls.Command(5, review.getId(), run.getRunId(), "PERSONAL", 1, erase);
        controls.request(review, erase);
        verify(events).publishEvent(expected);
        verifyNoInteractions(client);
        return expected;
    }

    @Test
    void shouldNotSendStopOrEraseForImportedHistory() {
        var imported = mock(ReviewRun.class);
        when(imported.getJobId()).thenReturn(UUID.randomUUID());
        when(runs.findByWorkspaceIdAndReviewId(5, review.getId())).thenReturn(List.of(imported));
        controls.request(review, false);
        controls.request(review, true);
        verifyNoInteractions(events, client);
    }

    @Test
    void shouldRetryErasureAfterAccountRemovalWithTheSameBindingAndNoPersonalIdentity() {
        var request = command(true);
        var ok = RuntimeProtocol.object().put("ok", true);
        ok.putObject("value").put("state", "absent");
        when(client.control(5, run.getRunId(), "system", 1, "PERSONAL", true))
                .thenReturn(RuntimeProtocol.object().put("ok", false), ok);
        review.setRequestedById(null);
        assertThatThrownBy(() -> controls.deliver(request)).isInstanceOf(IllegalStateException.class);
        controls.deliver(request);
        verify(client, times(2)).control(5, run.getRunId(), "system", 1, "PERSONAL", true);
    }

    @Test
    void shouldEraseTheTextRunsOfABoardWithItsReviewAndNotWithAStop() {
        var board = Review.builder()
                .workspaceId(5)
                .id(review.getId())
                .audience(ReviewAudience.BOARD)
                .build();
        controls.request(board, false);
        verifyNoInteractions(events);
        controls.request(board, true);
        for (var text : BoardTextRun.of(review.getId()))
            verify(events).publishEvent(new WorkspaceTextErasures.Erase(5, text.id()));
    }

    @Test
    void shouldNotStopACurrentReviewOrEraseALivePin() {
        review.setRuntimePin(RuntimeProtocol.object());
        controls.deliver(command(false));
        controls.deliver(command(true));
        verifyNoInteractions(client);
    }

    @Test
    void shouldStopAConfirmedCancellationWithTheStoredRequester() {
        review.requestCancel();
        var request = command(false);
        var reply = RuntimeProtocol.object().put("ok", true);
        reply.putObject("value").put("state", "canceled");
        when(client.control(5, run.getRunId(), "account:13", 1, "PERSONAL", false))
                .thenReturn(reply);
        controls.deliver(request);
        verify(client).control(5, run.getRunId(), "account:13", 1, "PERSONAL", false);
    }

    @Test
    void shouldPublishBeforeTheWorkspaceCascadeAndEraseAfterTheAssignmentIsGone() {
        var address = mock(ReviewRunRepository.Address.class);
        when(address.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        when(address.getRunId()).thenReturn(run.getRunId());
        when(address.getReviewId()).thenReturn(review.getId());
        when(tx.readOfWorkspace(eq(5L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(tx.writeOfWorkspace(eq(5L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.addresses(5, null)).thenReturn(List.of(address));
        controls.eraseBeforeDeletion(5, null);
        var command = new RuntimeControls.Command(5, review.getId(), run.getRunId(), "PERSONAL", 1, true);
        verify(events).publishEvent(command);
        var reply = RuntimeProtocol.object().put("ok", true);
        reply.putObject("value").put("state", "absent");
        when(client.control(5, run.getRunId(), "system", 1, "PERSONAL", true)).thenReturn(reply);
        controls.deliver(command);
        verify(client).control(5, run.getRunId(), "system", 1, "PERSONAL", true);
        verifyNoInteractions(reviews, details);
    }

    @Test
    void shouldRetireTheDetailsOfEachDeletedTrialOnce() {
        var other = UUID.randomUUID();
        var addresses = new ArrayList<ReviewRunRepository.Address>();
        for (var id : List.of(review.getId(), review.getId(), other)) {
            var address = mock(ReviewRunRepository.Address.class);
            when(address.getAudience()).thenReturn(ReviewAudience.OPERATIONAL);
            when(address.getRunId()).thenReturn(UUID.randomUUID());
            when(address.getReviewId()).thenReturn(id);
            addresses.add(address);
        }
        when(tx.readOfWorkspace(eq(5L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(runs.addresses(5, 3L)).thenReturn(addresses);
        controls.eraseBeforeDeletion(5, 3L);
        verify(details).retireDetails(5, List.of(review.getId(), other));
    }

    @Test
    void shouldStopOnlyTheEndedRunWhileASiblingIsStillActive() {
        var request = command(false);
        when(runs.findByWorkspaceIdAndRunId(5, run.getRunId())).thenReturn(Optional.of(run));
        controls.deliver(request);
        verifyNoInteractions(client);
        run.record(0, true, Instant.EPOCH);
        var reply = RuntimeProtocol.object().put("ok", true);
        reply.putObject("value").put("state", "canceled");
        when(client.control(5, run.getRunId(), "account:13", 1, "PERSONAL", false))
                .thenReturn(reply);
        controls.deliver(request);
        verify(client).control(5, run.getRunId(), "account:13", 1, "PERSONAL", false);
    }
}
