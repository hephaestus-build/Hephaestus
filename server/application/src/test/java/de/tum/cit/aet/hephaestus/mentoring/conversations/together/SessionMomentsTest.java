package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SessionTimers;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("unit")
class SessionMomentsTest {
    @Test
    void opensEachDeadlineInItsOwnWorkspace() {
        var repository = mock(SessionTimers.class);
        when(repository.workspaces(Instant.EPOCH)).thenReturn(List.of(1L, 2L));
        for (long ws : List.of(1L, 2L)) {
            when(repository.due(ws, Instant.EPOCH)).thenAnswer(call -> {
                assertThat(OrganizationJobs.currentWorkspace()).contains(ws);
                return List.of();
            });
        }
        var tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
        new SessionMoments(repository, mock(), tx, mock(), mock(), mock(), Clock.systemUTC()).advance(Instant.EPOCH);
        verify(repository).due(1, Instant.EPOCH);
        verify(repository).due(2, Instant.EPOCH);
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
    }

    @Test
    void shouldWakeTheOtherSessionsWhenOneWorkspaceAndOneTimerFail() {
        var repository = mock(SessionTimers.class);
        var locks = mock(WorkspaceLocks.class);
        UUID broken = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        when(repository.workspaces(Instant.EPOCH)).thenReturn(List.of(1L, 2L));
        when(repository.due(1, Instant.EPOCH)).thenThrow(new IllegalStateException("workspace"));
        when(repository.due(2, Instant.EPOCH)).thenReturn(List.of(broken, next));
        when(locks.holdActive(2)).thenReturn(true);
        doThrow(new IllegalStateException("timer"))
                .when(repository)
                .timeout(eq(2L), eq(broken), eq(Instant.EPOCH), any());
        var tx = new TransactionTemplate(mock(PlatformTransactionManager.class));

        new SessionMoments(repository, mock(), tx, locks, mock(), mock(), Clock.systemUTC()).advance(Instant.EPOCH);

        verify(repository).timeout(eq(2L), eq(next), eq(Instant.EPOCH), any());
    }
}
