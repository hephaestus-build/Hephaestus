package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the local data of a connection that ended, and records the end and the erasure. Each module erases its own rows
 * ({@link ConnectionDataErasure}); this class owns the order.
 */
@Component
public class ConnectionErasures implements SmartInitializingSingleton {
    private static final Logger log = LoggerFactory.getLogger(ConnectionErasures.class);

    // Providers, because an owner of rows can itself read connections.
    private final ObjectProvider<ConnectionDataErasure> owners;
    private final ObjectProvider<ConnectionStrategy> strategies;
    private final ConversationContextLocks context;
    private final PrivacyJournal journal;
    private final ConnectionRepository connections;
    private final ConnectionChangeLogWriter history;
    private final WorkspaceSummaryQuery workspaces;
    private final Clock clock;

    public ConnectionErasures(
            ObjectProvider<ConnectionDataErasure> owners,
            ObjectProvider<ConnectionStrategy> strategies,
            ConversationContextLocks context,
            PrivacyJournal journal,
            ConnectionRepository connections,
            ConnectionChangeLogWriter history,
            WorkspaceSummaryQuery workspaces,
            Clock clock) {
        this.owners = owners;
        this.strategies = strategies;
        this.context = context;
        this.journal = journal;
        this.connections = connections;
        this.history = history;
        this.workspaces = workspaces;
        this.clock = clock;
    }

    /** A provider that this server can connect, but whose data nobody erases, stops the start. */
    @Override
    public void afterSingletonsInstantiated() {
        strategies.stream().map(ConnectionStrategy::kind).forEach(this::ownersOf);
    }

    /**
     * Erases what the connection brought and records it. An erasure recovery manifest lists these records after its
     * recovery point (backup-restore.mdx), so a rolled-back erasure records nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(WorkspaceConnectionRef ref) {
        eraseAndRecord(ref);
    }

    private void eraseAndRecord(WorkspaceConnectionRef ref) {
        long connectionId = ref.connectionId();
        var ordered = ownersOf(ref.kind());
        ordered.forEach(owner -> owner.hold(ref));
        context.exclude(List.of(ref.workspaceId()));
        ordered.forEach(owner -> owner.erase(ref));
        journal.record(PrivacyJournalKind.CONNECTION_ERASED, target(ref.workspaceId(), connectionId));
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "connection.erased")
                .addKeyValue("connection.id", connectionId)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, ref.workspaceId())
                .log("The local data of an ended connection is erased"));
    }

    /**
     * What a disconnect does now, or nothing if this instance does not run the integration. The disconnect of an ended
     * connection only erases its data, so it leaves no step at the provider.
     *
     * @param tokenEnds whether the disconnect revokes the access token itself ({@link EndingTokens})
     */
    Optional<DisconnectEffects> effects(
            IntegrationKind kind, boolean ended, boolean appInstallation, boolean tokenEnds) {
        return strategies.stream()
                .filter(strategy -> strategy.kind() == kind)
                .findFirst()
                .map(strategy -> {
                    var steps = EnumSet.noneOf(ProviderStep.class);
                    if (!ended) steps.addAll(strategy.stepsAfterDisconnect(appInstallation));
                    if (tokenEnds) steps.remove(ProviderStep.REVOKE_ACCESS_TOKEN);
                    return effects(kind, steps);
                });
    }

    /** What a disconnect erases and keeps, from the owners that erase, with the steps that it leaves at the provider. */
    DisconnectEffects effects(IntegrationKind kind, Set<ProviderStep> atProvider) {
        var erased = EnumSet.noneOf(Erased.class);
        var kept = EnumSet.of(Kept.PROVIDER_CONTENT, Kept.WORKSPACE, Kept.CONVERSATIONS, Kept.CONNECTION_HISTORY);
        for (var owner : ownersOf(kind)) {
            erased.addAll(owner.erases(kind));
            kept.addAll(owner.keeps(kind));
        }
        return new DisconnectEffects(List.copyOf(erased), List.copyOf(kept), List.copyOf(atProvider));
    }

    /** Whether the date of an ended connection has come and its data is still there. */
    boolean isDue(@Nullable Instant eraseAfter) {
        return ConnectionLife.isDue(eraseAfter, clock.instant());
    }

    /** Confirms the record of an erasure that an earlier transaction committed. */
    void confirmPending(long workspaceId, long connectionId) {
        journal.confirmPending(PrivacyJournalKind.CONNECTION_ERASED, target(workspaceId, connectionId));
    }

    private List<ConnectionDataErasure> ownersOf(IntegrationKind kind) {
        var ordered = new ArrayList<ConnectionDataErasure>();
        for (Rows rows : Rows.values()) {
            var found = owners.stream()
                    .filter(owner -> owner.rows() == rows && owner.covers(kind))
                    .toList();
            if (found.size() != 1)
                throw new IllegalStateException("A " + kind + " connection needs exactly one owner that erases its "
                        + rows + " rows, but " + found.size() + " exist");
            ordered.addAll(found);
        }
        return ordered;
    }

    private static Map<String, Object> target(long workspaceId, long connectionId) {
        return Map.of("workspaceId", workspaceId, "connectionId", connectionId);
    }

    /**
     * Records that the connection ended and until when its data stays. An erasure recovery manifest lists this record, so
     * a restore ends the connection again also when its erasure had not run yet.
     *
     * @param removalOwed whether the end also has to remove what the connection installed at the provider
     */
    void recordEnd(long workspaceId, long connectionId, Instant eraseAfter, boolean removalOwed) {
        journal.record(
                PrivacyJournalKind.CONNECTION_REMOVED,
                Map.of(
                        "workspaceId",
                        workspaceId,
                        "connectionId",
                        connectionId,
                        "eraseAfter",
                        eraseAfter,
                        "providerResourceCleanupOwed",
                        removalOwed));
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "connection.removed")
                .addKeyValue("connection.id", connectionId)
                .addKeyValue("connection.erase_after", eraseAfter)
                .addKeyValue("connection.provider_resource_cleanup_owed", removalOwed)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .log("Connection ended; its local data waits for its erasure"));
    }

    /** Records that a reconnect keeps the data of a connection that had ended, so a restore does not erase it. */
    void recordKept(long workspaceId, long connectionId) {
        journal.record(PrivacyJournalKind.CONNECTION_KEPT, target(workspaceId, connectionId));
    }

    /**
     * The second step of an ending, in its own transaction: erases the data of a connection whose date has come. The
     * caller found it without a lock, so this checks it again: a reconnect or an erasure that committed first cleared the
     * date.
     *
     * @return whether it erased
     */
    @Transactional
    public boolean eraseDue(long workspaceId, long connectionId) {
        // The order of the transition that ended the connection: the workspace, the connection, the rows.
        if (workspaces.findStateForUpdate(workspaceId).isEmpty()) return false;
        if (connections
                .findAndLockLifecycleConnection(connectionId, workspaceId)
                .isEmpty()) return false;
        Connection ended = connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
        if (!isDue(ended.getEraseAfter())) return false;
        requireNoLiveConnection(ended, workspaceId);
        eraseAndRecord(
                new WorkspaceConnectionRef(ended.getKind(), workspaceId, ended.getProviderAccountId(), connectionId));
        history.record(
                ended,
                ConnectionState.DISCONNECTED,
                ConnectionState.DISCONNECTED,
                new Cause(
                        "DATA_ERASED",
                        "SYSTEM",
                        "connection-erasure",
                        "erasure-" + connectionId + "-" + ended.getLifecycleGeneration(),
                        "Erased after the connection ended"));
        ended.finishErasure();
        connections.save(ended);
        return true;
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
