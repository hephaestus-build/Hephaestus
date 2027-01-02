package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.List;

/** Clears identifying fields while retaining the configuration history. */
public interface AuditErasure {
    /** Those of the accounts that made a change, or in whose name one was made. */
    List<Long> findActors(Long[] accountIds);

    /** Those of the accounts whose role a change concerns. */
    List<Long> findRoleSubjects(Long[] accountIds);

    int unlinkConfigAuditEvents(Long accountId);

    int eraseRoleSubject(Long accountId);
}
