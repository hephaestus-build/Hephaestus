package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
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

    /** The connection of every workspace is the one that {@code now} names at that moment. */
    public static SourceWrites over(TransactionTemplate transactions, Supplier<ConnectionFencingToken> now) {
        return over(transactions, now, grant -> grant.equals(now.get()));
    }

    private static SourceWrites over(TransactionTemplate transactions, IntegrationKind kind, boolean holds) {
        return over(transactions, () -> new ConnectionFencingToken(1L, kind, 0L, 0L), grant -> holds);
    }

    private static SourceWrites over(
            TransactionTemplate transactions,
            Supplier<ConnectionFencingToken> now,
            Predicate<ConnectionFencingToken> holds) {
        var sources = mock(ActiveConnections.class);
        lenient().when(sources.findActive(anyLong(), any())).thenAnswer(call -> {
            var connection = now.get();
            var source = ActiveConnectionFixtures.token(
                    connection.kind(), connection.connectionId(), "https://scm.example.test");
            return Optional.of(ActiveConnectionFixtures.withGrant(source, connection));
        });
        lenient().when(sources.findActive(anyLong(), anyLong())).thenAnswer(call -> {
            var connection = now.get();
            if (connection.connectionId() != call.<Long>getArgument(1)) return Optional.empty();
            var source = ActiveConnectionFixtures.token(
                    connection.kind(), connection.connectionId(), "https://scm.example.test");
            return Optional.of(ActiveConnectionFixtures.withGrant(source, connection));
        });
        var workspaces = mock(WorkspaceSummaryQuery.class);
        lenient()
                .when(workspaces.findState(anyLong()))
                .thenReturn(Optional.of(new WorkspaceState(1L, "workspace", "ACTIVE", true)));
        var grants = mock(ConnectionLocks.class);
        lenient().when(grants.share(anyLong(), any())).thenAnswer(call -> holds.test(call.getArgument(1)));
        var workspaceLocks = mock(WorkspaceLocks.class);
        lenient().when(workspaceLocks.holdActive(anyLong())).thenReturn(true);
        return new SourceWrites(
                sources, workspaces, grants, workspaceLocks, transactions, mock(SyncRunFence.class), mock());
    }

    public static SourceGrant grant(long workspaceId, IntegrationKind kind) {
        return new SourceGrant(workspaceId, new ConnectionFencingToken(1L, kind, 0L, 0L));
    }
}
