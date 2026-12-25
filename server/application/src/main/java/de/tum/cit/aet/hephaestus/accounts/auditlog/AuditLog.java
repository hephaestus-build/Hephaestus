package de.tum.cit.aet.hephaestus.accounts.auditlog;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;

/** The kind of change determines its readers, its retention period and its transaction. */
public interface AuditLog {
    /** Records a setting in the caller's writable transaction. An unchanged update has no entry. */
    void record(ConfigAuditEntry entry);

    /** Returns false on write failure. A staged entry still depends on the caller's commit. */
    boolean adminAction(AdminAction action);
}
