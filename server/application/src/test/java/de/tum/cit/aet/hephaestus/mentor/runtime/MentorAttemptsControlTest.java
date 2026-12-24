package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The control pass locks an overdue request only at the version that its unlocked read saw (follow-up 6): when the
 * request moved to a newer version in between, the pass ends nothing, because the newer version's attempt is not the
 * one whose time ran out.
 */
@Tag("unit")
class MentorAttemptsControlTest {
    private static final long ACCOUNT = 7L;

    private final MentorAttemptRepository rows = mock(MentorAttemptRepository.class);
    private final PersonDataWriteFence fence = mock(PersonDataWriteFence.class);
    private final MentorAttempts attempts = new MentorAttempts(
            rows,
            mock(PersonDataCopyFence.class),
            mock(WorkspaceLocks.class),
            fence,
            mock(OwnerScope.class),
            mock(MentorAuthorization.class),
            mock(MentorSourceEvidence.class),
            List.of(),
            mock(MentorReviewSignals.class),
            mock(ExhaustedClaims.class),
            mock(ReviewEndings.class));

    @Test
    void shouldEndNothingWhenTheRequestMovedToANewerVersionAfterTheOverdueRead() {
        UUID request = UUID.randomUUID();
        var overdue = mock(MentorAttemptRepository.Overdue.class);
        when(overdue.getRequest()).thenReturn(request);
        when(overdue.getVersion()).thenReturn(1);
        when(overdue.getReason()).thenReturn("TIMED_OUT");
        when(fence.holdForAccountWrite(ACCOUNT)).thenReturn(true);
        when(rows.lockOwnerOrSkip(ACCOUNT)).thenReturn(Optional.of(ACCOUNT));
        when(rows.overdue(eq(ACCOUNT), eq("REVIEW"), anyInt(), anyInt())).thenReturn(List.of(overdue));
        // The request is at version 2 now, so the lock at the version the read saw finds no row.
        when(rows.lockLiveOrSkip(ACCOUNT, request, 1)).thenReturn(Optional.empty());

        assertThat(attempts.control(ACCOUNT, MentorRequest.Kind.REVIEW, 20)).isZero();

        verify(rows).lockLiveOrSkip(ACCOUNT, request, 1);
        verify(rows, never()).endLiveOrSkip(anyLong(), any(), any());
        verify(rows, never()).settle(anyLong(), any(), any(), any(), any());
    }
}
