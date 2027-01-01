package de.tum.cit.aet.hephaestus.accounts.auditlog;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.errors.ConfigAuditUnavailableException;

/**
 * The settings history includes workspace changes that workspace admins can read.
 * Actions for the whole instance stay in the separate history that only instance admins can read.
 * The kind of entry determines its readers, retention and transaction.
 */
public interface AuditLog {
    /**
     * Records a setting in the caller's writable transaction. A failed write rolls back the change.
     * An unchanged update has no entry. To explain a delivery, read the reasons saved with the decision.
     * The settings can change between the decision and delivery.
     *
     * @throws ConfigAuditUnavailableException if the recorder detects a read-only transaction
     */
    void record(ConfigAuditEntry entry);

    /**
     * Returns {@code false} if the write fails. Refuse the change on false if it requires an entry.
     * A staged entry still depends on the caller's commit. Model connections, models, price changes
     * other than repairs, sharing, the workspace connection switch and silent mode write independently.
     * A failed entry for these actions does not stop the change. Stopping restore checks also writes
     * independently, but requires that the entry succeeds first.
     */
    boolean adminAction(AdminAction action);

    /**
     * Records an access window for an instance admin who reaches a workspace without membership.
     * A failed write never fails the request. The next elevated request for this account and workspace tries again.
     */
    void elevatedAccess(long accountId, long workspaceId);
}
