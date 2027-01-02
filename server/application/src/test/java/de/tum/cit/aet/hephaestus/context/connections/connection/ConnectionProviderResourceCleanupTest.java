package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionProviderResourceCleanupTest {
    @Test
    void looksForPendingRemovalInTheWorkspaceThatRequestedIt() {
        var connections = mock(ConnectionRepository.class);
        when(connections.findByIdAndWorkspaceId(4L, 2L)).thenAnswer(call -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(2L);
            return Optional.empty();
        });
        var cleanup = new ConnectionProviderResourceCleanup(
                connections, mock(), mock(), mock(), mock(), mock(), mock(), Clock.systemUTC());
        cleanup.on(new ConnectionProviderResourceCleanupRequested(4, 2));
        verify(connections).findByIdAndWorkspaceId(4L, 2L);
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
    }
}
