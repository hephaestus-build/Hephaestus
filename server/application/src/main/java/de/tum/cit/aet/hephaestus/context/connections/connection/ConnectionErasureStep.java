package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures.Outcome;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.OpenProviderEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** One transaction per owner. The source owner commits the last deletion and the record of the erasure together. */
@Component
@RequiredArgsConstructor
@Slf4j
class ConnectionErasureStep {
    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionRepository connections;
    private final ConversationContextLocks context;
    private final PrivacyJournal journal;
    private final ConnectionChangeLogWriter history;
    private final OpenProviderEvents inbox;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final IntegrationCatalog tools;

    @Transactional
    public Outcome eraseDue(long workspaceId, long connectionId, long generation, ConnectionDataErasure owner) {
        // Another pass can finish, and an admin can connect and disconnect again between any two owners.
        if (workspaces.findStateForUpdate(workspaceId).isEmpty()
                || connections
                        .findAndLockLifecycleConnection(connectionId, workspaceId)
                        .isEmpty()) return Outcome.SKIPPED;
        var ended =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElseThrow();
        if (ended.getLifecycleGeneration() != generation
                || !ConnectionLife.isDue(ended.getEraseAfter(), clock.instant())) return Outcome.SKIPPED;
        var ref = ended.toRef();
        requireNoSharedData(ref);
        owner.hold(ref);
        context.exclude(List.of(workspaceId));
        if (owner.erase(ref) == ErasureProgress.MORE) return Outcome.MORE;
        if (owner.rows() == Rows.SOURCE) finish(ended, ref);
        return Outcome.DONE;
    }

    void recordErasure(WorkspaceConnectionRef ref) {
        // An owner can already have deleted the events of its tool in this transaction.
        inbox.endForDisconnect(ref.workspaceId(), ref.kind().path(), ref.connectionId());
        long connectionId = ref.connectionId();
        journal.record(
                PrivacyJournalKind.CONNECTION_ERASED, ConnectionErasures.target(ref.workspaceId(), connectionId));
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "connection.erased")
                .addKeyValue("connection.id", connectionId)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, ref.workspaceId())
                .log("The local data of an ended connection is erased"));
    }

    private void finish(Connection ended, WorkspaceConnectionRef ref) {
        recordErasure(ref);
        history.record(
                ended,
                ConnectionState.DISCONNECTED,
                ConnectionState.DISCONNECTED,
                new Cause(
                        "DATA_ERASED",
                        "SYSTEM",
                        "connection-erasure",
                        "erasure-" + ref.connectionId() + "-" + ended.getLifecycleGeneration(),
                        "Erased after the connection ended"));
        ended.finishErasure();
        connections.save(ended);
        events.publishEvent(new ConnectionLifecycleEvent.DataErased(ref.connectionId(), ref.workspaceId()));
    }

    /** A tool with one connection for each workspace can own rows that name only the workspace. */
    void requireNoSharedData(WorkspaceConnectionRef ref) {
        if (tools.storesDataByConnection(ref.kind())) return;
        if (connections.findViewsByWorkspaceId(ref.workspaceId()).stream()
                .anyMatch(other -> other.active()
                        && other.id() != ref.connectionId()
                        && other.kind().equals(ref.kind())))
            throw new IllegalStateException("A live connection still uses the data of this tool");
    }
}
