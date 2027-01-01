package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SourceWritesTest extends BaseUnitTest {
    @Test
    void renewsOnlyTheOriginalConnectionWhenTheKindIsAmbiguous() {
        var sources = mock(ActiveConnections.class);
        var workspaces = mock(WorkspaceSummaryQuery.class);
        var writes = new SourceWrites(sources, workspaces, mock(), mock(), mock(), mock(), mock());
        var source = ActiveConnectionFixtures.gitHubApp(2L, 3L);
        when(workspaces.findState(1L)).thenReturn(Optional.of(new WorkspaceState(1L, "workspace", "ACTIVE", true)));
        when(sources.findActive(1L, 2L)).thenReturn(Optional.of(source));
        var grant = new SourceWrites.SourceGrant(1L, source.fencingToken());

        assertThat(writes.renewed(grant)).isEqualTo(grant);
        assertThat(writes.find(1L, IntegrationKind.GITLAB, 2L)).isEmpty();
        when(sources.findActive(1L, 2L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> writes.renewed(grant)).isInstanceOf(ConnectionEndedException.class);
    }
}
