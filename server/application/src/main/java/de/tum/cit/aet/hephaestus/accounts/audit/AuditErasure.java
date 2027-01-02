package de.tum.cit.aet.hephaestus.accounts.audit;

/** Clears identifying fields while retaining the configuration history. */
public interface AuditErasure {
    int unlinkConfigAuditEvents(Long accountId);

    int eraseRoleSubject(Long accountId);
}
