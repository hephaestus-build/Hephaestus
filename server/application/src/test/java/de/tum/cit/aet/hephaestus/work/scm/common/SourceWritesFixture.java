package de.tum.cit.aet.hephaestus.work.scm.common;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Optional;
import org.springframework.transaction.support.TransactionTemplate;

/** Source writes of a test that is not about the connection. */
public final class SourceWritesFixture {
    private SourceWritesFixture() {}

    /** Every workspace has one GitHub connection that never ends. Each write runs in {@code transactions}. */
    public static SourceWrites over(TransactionTemplate transactions) {
        return over(transactions, IntegrationKind.GITHUB);
    }

    /** As {@link #over(TransactionTemplate)}, with a connection of {@code kind}. */
    public static SourceWrites over(TransactionTemplate transactions, IntegrationKind kind) {
        return over(transactions, kind, true);
    }

    /** Every workspace has one GitHub connection when a read begins, and it has ended when the answer is stored. */
    public static SourceWrites endedDuringTheRead(TransactionTemplate transactions) {
        return over(transactions, IntegrationKind.GITHUB, false);
    }

    private static SourceWrites over(TransactionTemplate transactions, IntegrationKind kind, boolean holds) {
        var sources = mock(SourceConnections.class);
        lenient()
                .when(sources.findActive(anyLong(), any()))
                .thenReturn(Optional.of(SourceConnectionFixtures.token(kind, 1L, "https://scm.example.test")));
        var workspaces = mock(WorkspaceSummaryQuery.class);
        lenient()
                .when(workspaces.findState(anyLong()))
                .thenReturn(Optional.of(new WorkspaceState(1L, "workspace", "ACTIVE", true)));
        var locks = mock(WorkspaceLocks.class);
        lenient().when(locks.holdActive(anyLong())).thenReturn(true);
        var grants = mock(ConnectionLocks.class);
        lenient().when(grants.share(anyLong(), any())).thenReturn(holds);
        return new SourceWrites(sources, workspaces, locks, grants, transactions);
    }

    public static SourceGrant grant(long workspaceId, IntegrationKind kind) {
        return new SourceGrant(workspaceId, new ConnectionFencingToken(1L, kind, 0L, 0L));
    }
}
