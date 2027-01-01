package de.tum.cit.aet.hephaestus.platform.audit.spi;

/** Clears identifying fields while retaining both audit trails. */
public interface AuditErasure {
    int redactAuthEvents(Long accountId);

    int unlinkConfigAuditEvents(Long accountId);

    int eraseRoleSubject(Long accountId);
}
