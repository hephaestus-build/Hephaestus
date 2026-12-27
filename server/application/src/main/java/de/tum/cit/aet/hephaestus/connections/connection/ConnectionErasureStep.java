package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures.Outcome;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.OpenProviderEvents;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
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
        requireNoLiveConnection(ended, workspaceId);
        var ref = ended.toRef();
        owner.hold(ref);
        context.exclude(List.of(workspaceId));
        if (owner.erase(ref) == ErasureProgress.MORE) return Outcome.MORE;
        if (owner.rows() == Rows.SOURCE) finish(ended, ref);
        return Outcome.DONE;
    }

    void recordErasure(WorkspaceConnectionRef ref) {
        // Slack deletes its own events, including handled messages. Figma has no inbox.
        switch (ref.kind()) {
            case GITHUB, GITLAB, OUTLINE ->
                inbox.endForDisconnect(ref.workspaceId(), ref.kind().path());
            case SLACK, FIGMA -> {}
        }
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

    /** The owners erase by workspace, so an erasure would also take the data of a live connection of the same family. */
    private void requireNoLiveConnection(Connection ended, long workspaceId) {
        var active = connections.findViewsByWorkspaceId(workspaceId).stream()
                .filter(other -> other.state() == ConnectionState.ACTIVE)
                .map(other -> ConnectionLifecycle.tool(other.kind()))
                .toList();
        if (ConnectionLife.takesDataOfActive(ConnectionLifecycle.tool(ended.getKind()), active))
            throw new IllegalStateException(
                    "The erasure would also take the data of the live connection. Disconnect it: "
                            + "this erases the data of both");
    }
}
