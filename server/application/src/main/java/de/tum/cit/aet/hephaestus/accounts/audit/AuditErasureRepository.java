package de.tum.cit.aet.hephaestus.accounts.audit;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface AuditErasureRepository extends Repository<ConfigAuditEvent, Long> {
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    @Query(value = """
        SELECT actor_account_id FROM config_audit_event WHERE workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
           AND actor_account_id = ANY(CAST(:accountIds AS bigint[]))
        UNION
        SELECT acting_account_id FROM config_audit_event WHERE workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
           AND acting_account_id = ANY(CAST(:accountIds AS bigint[]))
        ORDER BY 1
        """, nativeQuery = true)
    List<Long> findActors(@Param("workspaceId") @Nullable Long workspaceId, @Param("accountIds") Long[] accountIds);

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    @Query(value = """
        SELECT DISTINCT CAST(entity_id AS bigint) FROM config_audit_event
         WHERE workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
           AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ANY(CAST(CAST(:accountIds AS bigint[]) AS text[]))
         ORDER BY 1
        """, nativeQuery = true)
    List<Long> findRoleSubjects(
            @Param("workspaceId") @Nullable Long workspaceId, @Param("accountIds") Long[] accountIds);

    /** The append-only audit trigger permits nulling account references and snapshots for erasure. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE config_audit_event
           SET actor_account_id = CASE WHEN actor_account_id = :accountId THEN NULL ELSE actor_account_id END,
               acting_account_id = CASE WHEN acting_account_id = :accountId THEN NULL ELSE acting_account_id END,
               old_value = NULL, new_value = NULL
         WHERE workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
           AND (actor_account_id = :accountId OR acting_account_id = :accountId)
        """, nativeQuery = true)
    int unlinkConfigAuditEvents(@Param("workspaceId") @Nullable Long workspaceId, @Param("accountId") Long accountId);

    /** A change of the person's role that another person made keeps who made it and what changed. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE config_audit_event SET entity_id = 'ERASED'
         WHERE workspace_id IS NOT DISTINCT FROM CAST(:workspaceId AS bigint)
           AND entity_type = 'WORKSPACE_ROLE' AND entity_id = CAST(:accountId AS text)
        """, nativeQuery = true)
    int eraseRoleSubject(@Param("workspaceId") @Nullable Long workspaceId, @Param("accountId") Long accountId);
}
