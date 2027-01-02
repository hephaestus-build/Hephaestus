package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.List;

/** Clears identifying fields while retaining the configuration history. */
public interface AuditErasure {
    int unlinkConfigAuditEvents(Long accountId);

    int eraseRoleSubject(Long accountId);

    /** Erased accounts that an entry still names: a request that was already running can store one afterwards. */
    List<Long> erasedAccountsStillNamed();
}
