package de.tum.cit.aet.hephaestus.accounts.audit;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.AuditErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
@Transactional(readOnly = true)
interface AuditErasureRepository extends Repository<ConfigAuditEvent, Long>, AuditErasure {
    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    @WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
    @Query(value = """
        SELECT actor_account_id FROM config_audit_event WHERE actor_account_id = ANY(CAST(:accountIds AS bigint[]))
        UNION
        SELECT acting_account_id FROM config_audit_event WHERE acting_account_id = ANY(CAST(:accountIds AS bigint[]))
        ORDER BY 1
        """, nativeQuery = true)
    List<Long> findActors(@Param("accountIds") Long[] accountIds);

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    @WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
    @Query(value = """
        SELECT DISTINCT CAST(entity_id AS bigint) FROM config_audit_event
         WHERE entity_type = 'WORKSPACE_ROLE' AND entity_id = ANY(CAST(CAST(:accountIds AS bigint[]) AS text[]))
         ORDER BY 1
        """, nativeQuery = true)
    List<Long> findRoleSubjects(@Param("accountIds") Long[] accountIds);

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
