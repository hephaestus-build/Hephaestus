package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The basis of a board call, recorded in its read transaction only while its lease holds the attempt. */
@Tag("unit")
class MentorBoardAttemptsBasisTest {
    private final MentorBoardAttemptRepository attempts = mock(MentorBoardAttemptRepository.class);
    private final MentorAttemptBasisRecorder basis = mock(MentorAttemptBasisRecorder.class);
    private final MentorBoardAttempts boardAttempts = new MentorBoardAttempts(
            attempts,
            mock(MentorBoardOwnerRepository.class),
            mock(WorkspaceLocks.class),
            mock(PersonDataCopyFence.class),
            mock(OwnerScope.class),
            mock(BoardReviewEndings.class),
            mock(ReviewKeyLock.class),
            mock(SharedWorkAiCheck.class),
            List.of(),
            basis);

    private final BoardAttemptLease lease = new BoardAttemptLease(
            new ReviewScope.Board(41, 70L),
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            MentorAttempt.WorkClass.BACKGROUND,
            3,
            UUID.randomUUID(),
            Instant.parse("2026-12-03T09:05:00Z"));
    private final List<BasisEdge> edges = List.of(
            new BasisEdge(BasisKind.RESULT, UUID.randomUUID().toString(), "1", Instant.parse("2026-12-03T09:00:00Z")));

    @Test
    void shouldRecordWhatTheCallReadWhileTheLeaseHoldsTheAttempt() {
        var attempt = mock(MentorAttempt.class);
        held(true);
        when(attempts.attemptOf(41, lease.board().boardId(), lease.attemptId())).thenReturn(Optional.of(attempt));

        assertThat(boardAttempts.recordBasis(lease, edges)).isTrue();

        verify(basis).record(attempt, edges);
    }

    @Test
    void shouldRecordNothingForALeaseThatNoLongerHoldsTheAttempt() {
        held(false);

        assertThat(boardAttempts.recordBasis(lease, edges)).isFalse();

        verifyNoInteractions(basis);
    }

    private void held(boolean holds) {
        var held = mock(MentorAttemptRepository.Held.class);
        when(held.getHeld()).thenReturn(holds);
        when(held.getLive()).thenReturn(true);
        when(held.getCurrent()).thenReturn(true);
        when(attempts.held(41, lease.board().boardId(), lease.attemptId(), lease.leaseEpoch(), lease.leaseToken()))
                .thenReturn(held);
    }
}
