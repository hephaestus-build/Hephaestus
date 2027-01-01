package de.tum.cit.aet.hephaestus.platform.audit.spi;

import java.util.Map;
import java.util.Set;

/** Resolve the accounts on one authorized page of either audit trail. Missing accounts have no entry. */
public interface AuditAccounts {
    Map<Long, ConfigAuditActorRefDTO> auditIdentities(Set<Long> ids);
}
