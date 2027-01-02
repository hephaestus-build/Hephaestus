package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SessionTimers;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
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
}
