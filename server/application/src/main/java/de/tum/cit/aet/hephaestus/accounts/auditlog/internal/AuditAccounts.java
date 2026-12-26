package de.tum.cit.aet.hephaestus.accounts.auditlog.internal;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditActorRefDTO;
import java.util.Map;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/** Resolve the accounts on one authorized page of either audit trail. Missing accounts have no entry. */
@NamedInterface("audit-accounts")
public interface AuditAccounts {
    Map<Long, ConfigAuditActorRefDTO> auditIdentities(Set<Long> ids);
}
