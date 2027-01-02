package de.tum.cit.aet.hephaestus.accounts.identities.domain;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityAttributes;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Identity keys are provider, subject and team—not email. Email lookup belongs to contact data, not
 * authentication.
 */
@Repository
@WorkspaceAgnostic("Federated-login associations are user-scoped, resolved by (provider, subject) at login")
@Transactional(readOnly = true)
public interface IdentityRepository extends JpaRepository<Identity, Long> {
    /** Read identifiers and registrations in one statement, including in a read-committed erasure. */
    @Query(value = """
        SELECT l.registration_id, i.identifier
        FROM identity i
        JOIN login_provider l ON l.type = 'OIDC' AND l.server_id = i.server_id
        WHERE i.account_id = :accountId AND i.identifier IS NOT NULL
        """, nativeQuery = true)
    List<IdentityAttributes.StoredIdentifier> findStoredIdentifiers(@Param("accountId") long accountId);

    // Both identifier reads check the caller's login provider row in the same statement. Deleting a provider clears
    // its identifiers in the transaction that deletes the row, and (type, base_url) is unique, so a replacement for
    // the same issuer exists only after that commit. One statement snapshot therefore sees the row with no
    // replacement's value, or no row, whatever isolation the caller's transaction runs at.
    @Query(value = """
        SELECT identifier FROM identity
         WHERE server_id = :serverId AND account_id = :accountId
           AND provider_team_id = '' AND disabled_at IS NULL AND identifier IS NOT NULL
           AND EXISTS (SELECT 1 FROM login_provider WHERE id = :loginProviderId AND server_id = :serverId)
        """, nativeQuery = true)
    Optional<String> findIdentifier(
            @Param("accountId") long accountId,
            @Param("serverId") long serverId,
            @Param("loginProviderId") long loginProviderId);

    @Query(value = """
        SELECT account_id FROM identity
         WHERE server_id = :serverId AND identifier = :identifier AND provider_team_id = '' AND disabled_at IS NULL
           AND EXISTS (SELECT 1 FROM login_provider WHERE id = :loginProviderId AND server_id = :serverId)
         LIMIT :limit
        """, nativeQuery = true)
    List<Long> findIdentifierHolders(
            @Param("serverId") long serverId,
            @Param("loginProviderId") long loginProviderId,
            @Param("identifier") String identifier,
            @Param("limit") int limit);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE Identity i SET i.identifier = NULL
         WHERE i.serverId = :serverId AND i.identifier IS NOT NULL
        """)
    void clearOidcIdentifiers(@Param("serverId") long serverId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE Identity i SET i.identifier = :identifier
         WHERE i.serverId = :serverId AND i.providerUserKey = :subject
           AND i.providerTeamId = '' AND i.disabledAt IS NULL AND i.account.id = :accountId
        """)
    void updateOidcIdentifier(
            @Param("serverId") long serverId,
            @Param("subject") String subject,
            @Param("accountId") long accountId,
            @Param("identifier") @Nullable String identifier);

    @Query(value = "SELECT account_id FROM identity WHERE id=:identityId", nativeQuery = true)
    Optional<Long> findOwnerId(@Param("identityId") long identityId);

    @Query(value = """
        SELECT count(pg_advisory_xact_lock(k)) FROM (
          SELECT DISTINCT hashtextextended(jsonb_build_array(p,s,t)::text,0) k
          FROM unnest(CAST(:providers AS bigint[]),CAST(:subjects AS text[]),CAST(:teams AS text[])) AS keys(p,s,t)
          ORDER BY k
        ) ordered_keys
        """, nativeQuery = true)
    long lockOwnership(
            @Param("providers") Long[] providers, @Param("subjects") String[] subjects, @Param("teams") String[] teams);

    /** The account that holds a subject is the one of the enabled link, else of the newest link. */
    String HOLDER_FIRST = " ORDER BY CASE WHEN i.disabledAt IS NULL THEN 0 ELSE 1 END, i.id DESC";

    @Query("""
        SELECT i FROM Identity i JOIN FETCH i.account
        WHERE i.serverId = :serverId AND i.providerUserKey = :key AND i.providerTeamId = :providerTeamId
        """ + HOLDER_FIRST)
    List<Identity> findByExactKey(
            @Param("serverId") long serverId, @Param("key") String key, @Param("providerTeamId") String providerTeamId);

    /** The links that {@link #findByExactKey} returns, for many subjects and in the same order for each. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository$Holder(
            i.providerUserKey, i.account.id)
        FROM Identity i
        WHERE i.serverId = :serverId AND i.providerUserKey IN :keys AND i.providerTeamId = :providerTeamId
        """ + HOLDER_FIRST)
    List<Holder> findHolders(
            @Param("serverId") long serverId,
            @Param("keys") Collection<String> keys,
            @Param("providerTeamId") String providerTeamId);

    record Holder(String subject, long accountId) {}

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        DELETE FROM Identity i
        WHERE i.serverId = :serverId AND i.providerUserKey = :subject AND i.providerTeamId = :providerTeamId
          AND i.disabledAt IS NOT NULL AND i.account.id <> :linkingAccountId
        """)
    void deleteDisconnectedLinksOfOtherAccounts(
            @Param("serverId") long serverId,
            @Param("subject") String subject,
            @Param("providerTeamId") String providerTeamId,
            @Param("linkingAccountId") long linkingAccountId);

    List<Identity> findByAccount_Id(Long accountId);

    /**
     * Resolves a provider identity only while its link is enabled; does not imply the account is
     * active.
     */
    @Query("""
        SELECT il
          FROM Identity il
         WHERE il.serverId = :gitServerId
           AND il.providerUserKey = :subject
           AND COALESCE(il.providerTeamId, '') = COALESCE(:teamId, '')
           AND il.disabledAt IS NULL
        """)
    Optional<Identity> findActiveByProviderSubject(
            @Param("gitServerId") Long gitServerId,
            @Param("subject") String subject,
            @Param("teamId") @Nullable String teamId);

    /** Unlink sets disabled_at. A foreign key alone would not block that update. */
    @Query(value = """
            SELECT i.provider_user_key, i.account_id, i.id FROM identity i JOIN account a ON a.id=i.account_id
            WHERE i.server_id=:serverId AND i.provider_team_id=:teamId AND i.provider_user_key IN (:subjects)
              AND i.disabled_at IS NULL AND a.status='ACTIVE'
            ORDER BY i.id FOR SHARE OF i
            """, nativeQuery = true)
    List<ActiveOwner> holdActiveLinks(
            @Param("serverId") long serverId,
            @Param("subjects") Collection<String> subjects,
            @Param("teamId") String teamId);

    record ActiveOwner(String subject, long accountId, long identityId) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository$ActiveOwner(
            i.providerUserKey, i.account.id, i.id)
        FROM Identity i
        WHERE i.serverId = :serverId AND i.providerUserKey IN :subjects
          AND COALESCE(i.providerTeamId, '') = COALESCE(:teamId, '')
          AND i.disabledAt IS NULL AND i.account.status = :status
        """)
    List<ActiveOwner> findEnabledOwners(
            @Param("serverId") Long serverId,
            @Param("subjects") Collection<String> subjects,
            @Param("teamId") @Nullable String teamId,
            @Param("status") Account.Status status);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE Identity il
           SET il.lastLoginAt = :now
         WHERE il.id = :id
        """)
    int touchLastLogin(@Param("id") Long id, @Param("now") Instant now);

    /** Moves the date of a stored identity up to a later one. The entity cannot: it writes the column once. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE identity SET linked_at = :date
         WHERE server_id = :serverId AND provider_user_key = :subject AND provider_team_id = :providerTeamId
           AND linked_at < :date
        """, nativeQuery = true)
    void raiseLinkedAt(
            @Param("serverId") long serverId,
            @Param("subject") String subject,
            @Param("providerTeamId") String providerTeamId,
            @Param("date") Instant date);

    /** Gives an identity that a restore recovery made the date that the lost one had. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "UPDATE identity SET linked_at = :date WHERE id = :id", nativeQuery = true)
    void restoreLinkedAt(@Param("id") long id, @Param("date") Instant date);

    /**
     * Active identity links in linking order, keeping the representative actor stable when another
     * is linked.
     */
    @Query("""
        SELECT il
          FROM Identity il
         WHERE il.account.id = :accountId
           AND il.disabledAt IS NULL
         ORDER BY il.id
        """)
    List<Identity> findActiveByAccountId(@Param("accountId") Long accountId);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository$ActiveLink(
            i.account.id, i.id, i.serverId, i.providerUserKey, i.providerTeamId)
        FROM Identity i
        WHERE i.account.id IN :accountIds AND i.disabledAt IS NULL ORDER BY i.id
        """)
    List<ActiveLink> findActiveLinksByAccountIds(@Param("accountIds") Collection<Long> accountIds);

    /** An enabled link of an account. */
    record ActiveLink(long accountId, long identityId, long serverId, String providerUserKey, String providerTeamId) {}

    /** Every link of the accounts, disabled ones too, with its account. */
    @Query("SELECT i FROM Identity i JOIN FETCH i.account WHERE i.account.id IN :accountIds ORDER BY i.id")
    List<Identity> findByAccountIds(@Param("accountIds") Collection<Long> accountIds);

    /** The accounts with an enabled link in this provider's namespace and none in the other namespaces. */
    @Query(value = """
            SELECT DISTINCT i.account_id FROM identity i
             WHERE i.server_id = :serverId AND i.disabled_at IS NULL
               AND NOT EXISTS (
                   SELECT FROM identity other
                    WHERE other.account_id = i.account_id AND other.disabled_at IS NULL
                      AND other.server_id = ANY(CAST(:otherServerIds AS bigint[])))
             ORDER BY i.account_id
            """, nativeQuery = true)
    List<Long> findAccountsSigningInOnlyThrough(
            @Param("serverId") long serverId, @Param("otherServerIds") Long[] otherServerIds);

    /** Whether an active account holds an enabled link in the provider's namespace. */
    @Query(value = """
            SELECT EXISTS (
                SELECT FROM identity i
                JOIN account a ON a.id = i.account_id
                WHERE i.server_id = :serverId AND i.disabled_at IS NULL AND a.status = 'ACTIVE'
            )
            """, nativeQuery = true)
    boolean existsActiveLinkOfActiveAccount(@Param("serverId") long serverId);

    /**
     * How many active accounts hold an enabled link in the provider's namespace and none in the namespaces of
     * {@code otherServerIds}.
     */
    @Query(value = """
            SELECT count(*) FROM account a
            WHERE a.status = 'ACTIVE'
              AND EXISTS (
                SELECT FROM identity i
                WHERE i.account_id = a.id AND i.disabled_at IS NULL AND i.server_id = :serverId
              )
              AND NOT EXISTS (
                SELECT FROM identity i
                WHERE i.account_id = a.id AND i.disabled_at IS NULL
                  AND i.server_id = ANY(CAST(:otherServerIds AS bigint[]))
              )
            """, nativeQuery = true)
    long countActiveAccountsLinkedOnlyTo(
            @Param("serverId") long serverId, @Param("otherServerIds") Long[] otherServerIds);

    /** Whether the account holds the exact active link; it takes no lock, because the account row guards an unlink. */
    @Query(value = """
            SELECT EXISTS (
                SELECT FROM identity
                WHERE account_id = :accountId AND server_id = :serverId AND provider_user_key = :subject
                  AND provider_team_id = :providerTeamId AND disabled_at IS NULL
            )
            """, nativeQuery = true)
    boolean isActiveLink(
            @Param("accountId") long accountId,
            @Param("serverId") long serverId,
            @Param("subject") String subject,
            @Param("providerTeamId") String providerTeamId);

    /** Confirms the exact source identity after the account locks are held. */
    @Query(value = """
            SELECT EXISTS (
                SELECT FROM identity
                WHERE account_id = :accountId AND server_id = :serverId AND provider_user_key = :subject
                  AND provider_team_id = :providerTeamId AND disabled_at IS NULL
                FOR SHARE
            )
            """, nativeQuery = true)
    boolean lockActiveIdentity(
            @Param("accountId") long accountId,
            @Param("serverId") long serverId,
            @Param("subject") String subject,
            @Param("providerTeamId") String providerTeamId);

    /** Clears the loaded identities: one that still names the absorbed account would stop its deletion. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Identity i SET i.account.id = :target WHERE i.account.id = :source")
    int absorbAccount(@Param("target") long target, @Param("source") long source);

    /**
     * Serializes the last-identity guard across concurrent unlinks, preventing both from removing
     * their links after independently observing another active link.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT il
          FROM Identity il
         WHERE il.account.id = :accountId
           AND il.disabledAt IS NULL
        """)
    List<Identity> findActiveByAccountIdForUpdate(@Param("accountId") Long accountId);
}
