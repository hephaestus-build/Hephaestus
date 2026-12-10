package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The basis of a team call, recorded in its read transaction only while its lease holds the attempt. */
@Tag("unit")
class MentorTeamAttemptsBasisTest {
    private final MentorTeamAttemptRepository attempts = mock(MentorTeamAttemptRepository.class);
    private final MentorAttemptBasisRecorder basis = mock(MentorAttemptBasisRecorder.class);
    private final MentorTeamAttempts teamAttempts = new MentorTeamAttempts(
            attempts,
            mock(MentorTeamOwnerRepository.class),
            mock(WorkspaceLocks.class),
            mock(PersonDataCopyFence.class),
            mock(OwnerScope.class),
            mock(TeamReviewEndings.class),
            mock(ReviewKeyLock.class),
            mock(TeamAiReviewCheck.class),
            mock(ProjectTeams.class),
            mock(PersonDataWriteFence.class),
            List.of(),
            basis,
            mock(MentorReviewRepository.class));

    private final TeamAttemptLease lease = new TeamAttemptLease(
            new ReviewScope.Team(41, UUID.randomUUID()),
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
        when(attempts.attemptOf(41, lease.team().teamId(), lease.attemptId())).thenReturn(Optional.of(attempt));

        assertThat(teamAttempts.recordBasis(lease, edges)).isTrue();

        verify(basis).record(attempt, edges);
    }

    @Test
    void shouldRecordNothingForALeaseThatNoLongerHoldsTheAttempt() {
        held(false);

        assertThat(teamAttempts.recordBasis(lease, edges)).isFalse();

        verifyNoInteractions(basis);
    }

    private void held(boolean holds) {
        var held = mock(MentorAttemptRepository.Held.class);
        when(held.getHeld()).thenReturn(holds);
        when(held.getLive()).thenReturn(true);
        when(held.getCurrent()).thenReturn(true);
        when(attempts.held(41, lease.team().teamId(), lease.attemptId(), lease.leaseEpoch(), lease.leaseToken()))
                .thenReturn(held);
    }
}
