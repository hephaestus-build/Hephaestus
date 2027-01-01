package de.tum.cit.aet.hephaestus.platform.audit.auth;

import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
interface AuditErasureRepository extends Repository<AuthEvent, AuthEvent.Id>, AuditErasure {
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE auth_event SET ip_inet = NULL, user_agent = NULL, details = NULL,
                account_id = CASE WHEN account_id = :accountId THEN NULL ELSE account_id END,
                acting_account_id = CASE WHEN acting_account_id = :accountId THEN NULL ELSE acting_account_id END
             WHERE account_id = :accountId OR acting_account_id = :accountId
        """, nativeQuery = true)
    int redactAuthEvents(@Param("accountId") Long accountId);

    /** The append-only audit trigger permits nulling account references and snapshots for erasure. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
    @Modifying
    @Query(value = """
        UPDATE config_audit_event
           SET actor_account_id = CASE WHEN actor_account_id = :accountId THEN NULL ELSE actor_account_id END,
               acting_account_id = CASE WHEN acting_account_id = :accountId THEN NULL ELSE acting_account_id END,
               old_value = NULL, new_value = NULL
         WHERE actor_account_id = :accountId OR acting_account_id = :accountId
        """, nativeQuery = true)
    int unlinkConfigAuditEvents(@Param("accountId") Long accountId);

    /** A change of the person's role that another person made keeps who made it and what changed. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
    @Modifying
    @Query(value = """
        UPDATE config_audit_event SET entity_id = 'ERASED'
         WHERE entity_type = 'WORKSPACE_ROLE' AND entity_id = CAST(:accountId AS text)
        """, nativeQuery = true)
    int eraseRoleSubject(@Param("accountId") Long accountId);
}
