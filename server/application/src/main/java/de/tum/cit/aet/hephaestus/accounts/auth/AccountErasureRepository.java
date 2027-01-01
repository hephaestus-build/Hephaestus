package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes or anonymises one account's rows. Most tables here belong to the account and to no workspace, which the
 * type-level marker states. The methods that reach a workspace's rows carry their own marker, which the tenancy check
 * honours (ADR 0077).
 */
@WorkspaceAgnostic("Account erasure is account-scoped; the rows it removes span every workspace")
@Transactional(readOnly = true)
interface AccountErasureRepository extends Repository<Account, Long> {

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM account_feature WHERE account_id = :accountId", nativeQuery = true)
    void deleteFeatures(@Param("accountId") Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "DELETE FROM account_public_activity_hidden_by_default WHERE account_id = :accountId",
            nativeQuery = true)
    void deletePublicActivityHiddenByDefault(@Param("accountId") Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM identity WHERE account_id = :accountId", nativeQuery = true)
    void deleteIdentities(@Param("accountId") Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM client_sign_in_handoff WHERE account_id = :accountId", nativeQuery = true)
    void deleteSignInHandoffs(@Param("accountId") Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM client_session WHERE account_id = :accountId", nativeQuery = true)
    void deleteClientSessions(@Param("accountId") Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM issued_jwt WHERE account_id = :accountId", nativeQuery = true)
    void deleteIssuedTokens(@Param("accountId") Long accountId);

    // See "Account export locks" in docs/contributor/transactions.mdx.
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
                WITH locked AS MATERIALIZED (
                    SELECT id FROM account_export WHERE account_id = :accountId ORDER BY id FOR UPDATE
                )
                DELETE FROM account_export WHERE id IN (SELECT id FROM locked)
                """, nativeQuery = true)
    void deleteExports(@Param("accountId") Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "UPDATE consent_decision SET account_id = NULL WHERE account_id = :accountId", nativeQuery = true)
    void unlinkConsentDecisions(@Param("accountId") Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE auth_event SET ip_inet = NULL, user_agent = NULL, details = NULL,
                account_id = CASE WHEN account_id = :accountId THEN NULL ELSE account_id END,
                acting_account_id = CASE WHEN acting_account_id = :accountId THEN NULL ELSE acting_account_id END
             WHERE account_id = :accountId OR acting_account_id = :accountId
        """, nativeQuery = true)
    int redactAuthEvents(@Param("accountId") Long accountId);

    /** Erased accounts that an audit row still names: a request that was already running can store one afterwards. */
    @WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
    @Query(value = """
        SELECT a.id FROM account a JOIN auth_event e ON e.account_id = a.id WHERE a.status = 'DELETED'
        UNION
        SELECT a.id FROM account a JOIN auth_event e ON e.acting_account_id = a.id WHERE a.status = 'DELETED'
        UNION
        SELECT a.id FROM account a JOIN config_audit_event c ON c.actor_account_id = a.id WHERE a.status = 'DELETED'
        UNION
        SELECT a.id FROM account a JOIN config_audit_event c ON c.acting_account_id = a.id WHERE a.status = 'DELETED'
        UNION
        SELECT a.id FROM account a
          JOIN config_audit_event c ON c.entity_type = 'WORKSPACE_ROLE' AND c.entity_id = CAST(a.id AS text)
         WHERE a.status = 'DELETED'
        ORDER BY 1
        """, nativeQuery = true)
    List<Long> findErasedAccountsInAuditRows();

    /** The append-only audit trigger permits nulling account references and snapshots for erasure. */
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
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
    @Modifying
    @Query(value = """
        UPDATE config_audit_event SET entity_id = 'ERASED'
         WHERE entity_type = 'WORKSPACE_ROLE' AND entity_id = CAST(:accountId AS text)
        """, nativeQuery = true)
    int eraseRoleSubject(@Param("accountId") Long accountId);
}
