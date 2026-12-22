package de.tum.cit.aet.hephaestus.work.scm.common;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Optional;
import org.springframework.transaction.support.TransactionTemplate;

/** Source writes of a test that is not about the connection. */
public final class SourceWritesFixture {
    private static final ConnectionGrant GRANT = new ConnectionGrant(1L, IntegrationKind.GITHUB, 0L, 0L);

    private SourceWritesFixture() {}

    /** Every workspace has one GitHub connection that never ends. Each write runs in {@code transactions}. */
    public static SourceWrites over(TransactionTemplate transactions) {
        var sources = mock(SourceConnections.class);
        lenient()
                .when(sources.findActive(anyLong(), any()))
                .thenReturn(Optional.of(SourceConnectionFixtures.withGrant(
                        SourceConnectionFixtures.gitHubToken(1L, "https://github.com"), GRANT)));
        var workspaces = mock(WorkspaceSummaryQuery.class);
        lenient()
                .when(workspaces.findState(anyLong()))
                .thenReturn(Optional.of(new WorkspaceState(1L, "workspace", "ACTIVE", true)));
        var locks = mock(WorkspaceLocks.class);
        lenient().when(locks.holdActive(anyLong())).thenReturn(true);
        var grants = mock(ConnectionGrants.class);
        lenient().when(grants.share(anyLong(), any())).thenReturn(true);
        return new SourceWrites(sources, workspaces, locks, grants, transactions);
    }
}
