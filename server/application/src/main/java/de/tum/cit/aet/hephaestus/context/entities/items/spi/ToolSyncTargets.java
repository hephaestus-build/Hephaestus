package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import java.util.List;
import java.util.Optional;

/**
 * What the sync of one source-control tool stores about each monitored repository. Each tool has one bean, and
 * {@link de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider} is the only caller: it checks first that the
 * running sync still holds its job and its connection. The ids of monitors are unique over all tools, so the bean whose
 * {@link #find} answers has the row. A method answers nothing, and changes nothing, for an id of another tool.
 *
 * <p>Every write joins the caller's transaction.
 */
public interface ToolSyncTargets extends ToolSyncProgress, ToolReaderProofs, ToolRepositoryChecks {
    Optional<SyncTarget> find(long syncTargetId);

    /**
     * As {@link #find}, with the row locked until the transaction ends and read again from the database: it is what other
     * replicas committed, also if this transaction read the row before.
     */
    Optional<SyncTarget> lock(long syncTargetId);

    /** The sync targets of this connection, also of an ended one. */
    List<SyncTarget> ofConnection(long workspaceId, long connectionId);

    /** The sync targets of this repository in every workspace whose current source monitors it. */
    List<SyncTarget> ofRepository(long serverId, long nativeId);
}
