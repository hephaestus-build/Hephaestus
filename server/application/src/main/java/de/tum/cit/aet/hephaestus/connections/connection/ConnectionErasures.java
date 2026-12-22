package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the local data of a connection that ends, in the transaction that ends it, and records the erasure. Each
 * module erases its own rows ({@link ConnectionDataErasure}); this class owns the order.
 */
@Component
public class ConnectionErasures implements SmartInitializingSingleton {
    private static final Logger log = LoggerFactory.getLogger(ConnectionErasures.class);

    // Providers, because an owner of rows can itself read connections.
    private final ObjectProvider<ConnectionDataErasure> owners;
    private final ObjectProvider<ConnectionStrategy> strategies;
    private final ConversationContextLocks context;
    private final PrivacyJournal journal;

    public ConnectionErasures(
            ObjectProvider<ConnectionDataErasure> owners,
            ObjectProvider<ConnectionStrategy> strategies,
            ConversationContextLocks context,
            PrivacyJournal journal) {
        this.owners = owners;
        this.strategies = strategies;
        this.context = context;
        this.journal = journal;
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
    public void erase(IntegrationRef ref) {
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
                .log("Connection disconnected and its local data erased"));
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
}
