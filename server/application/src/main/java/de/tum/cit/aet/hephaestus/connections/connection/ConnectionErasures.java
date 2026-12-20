package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Records that a disconnect erased a connection's local data, once its transaction commits. An erasure recovery
 * manifest lists these after its recovery point (backup-restore.mdx), so a rolled-back erasure records nothing.
 */
public final class ConnectionErasures {
    private static final Logger log = LoggerFactory.getLogger(ConnectionErasures.class);

    private ConnectionErasures() {}

    public static void record(PrivacyJournal journal, long connectionId, long workspaceId) {
        journal.record(
                PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", workspaceId, "connectionId", connectionId));
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "connection.erased")
                .addKeyValue("connection.id", connectionId)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .log("Connection disconnected and its local data erased"));
    }
}
