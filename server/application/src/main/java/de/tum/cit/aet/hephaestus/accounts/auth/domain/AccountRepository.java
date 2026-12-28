package de.tum.cit.aet.hephaestus.accounts.auth.domain;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditActorRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auditlog.internal.AuditAccounts;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRestoreNotices;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Cross-module handle on {@link Account}. The auth module owns account mutations. */
@Repository
@WorkspaceAgnostic(
        "Account is the Hephaestus-native principal; it spans workspaces (membership lives on" + " Membership)")
public interface AccountRepository extends JpaRepository<Account, Long>, AuditAccounts, AccountRestoreNotices {
    @Override
    default Map<Long, ConfigAuditActorRefDTO> auditIdentities(Set<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return findAllById(ids).stream()
                .collect(Collectors.toMap(
                        a -> Objects.requireNonNull(a.getId()),
                        a -> new ConfigAuditActorRefDTO(
                                Objects.requireNonNull(a.getId()), a.getDisplayName(), a.getPrimaryEmail()),
                        (a, b) -> a));
    }

    Optional<Account> findByPasskeyUserHandle(String handle);

    boolean existsByAppRole(Account.AppRole appRole);

    /** Serializes the first-bootstrap decision across server replicas, including an initially empty admin set. */
    @Query(
            value = "SELECT count(pg_advisory_xact_lock(hashtextextended('account-admin-bootstrap',0)))",
            nativeQuery = true)
    long lockAdministratorBootstrap();

    /**
     * Whether nobody ever took the account over: a sign-in and a link each mark the identity that they proved, and a
     * roster marks none. A block hides this from the status.
     */
    @Query("""
        SELECT COUNT(a) > 0 FROM Account a
        WHERE a.id = :accountId AND (a.status = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.UNCLAIMED
          OR (a.status <> de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.ACTIVE
            AND EXISTS (SELECT 1 FROM Identity i WHERE i.account = a)
            AND NOT EXISTS (
              SELECT 1 FROM Identity i WHERE i.account = a AND (i.lastLoginAt IS NOT NULL
                OR i.linkedVia <> de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity.LinkedVia.ROSTER))))
        """)
    boolean neverClaimed(@Param("accountId") long accountId);

    default boolean lockBootstrapAndCheckAdministratorHistory() {
        lockAdministratorBootstrap();
        return existsByAppRole(Account.AppRole.APP_ADMIN);
    }

    @Modifying
    @Query(value = """
        INSERT INTO identity_restriction (id, provider_id, provider_user_key, provider_team_id, kind)
        SELECT gen_random_uuid(), l.provider_id, l.provider_user_key, l.provider_team_id, 'HIDE_PUBLIC' FROM identity l
        JOIN account a ON a.id = l.account_id
        JOIN identity_provider p ON p.id = l.provider_id
        WHERE a.id = :accountId AND p.type IN ('GITHUB', 'GITLAB')
          AND (NOT a.public_activity_visible OR a.status IN ('DELETING', 'DELETED'))
        ON CONFLICT (provider_id, provider_user_key, provider_team_id, kind) DO NOTHING
        """, nativeQuery = true)
    int retainPublicActivityObjections(@Param("accountId") long accountId);

    @Modifying
    @Query(value = """
        DELETE FROM identity_restriction o USING identity l
        WHERE l.account_id = :accountId AND l.provider_id = o.provider_id AND l.provider_user_key = o.provider_user_key AND l.provider_team_id = o.provider_team_id AND o.kind = 'HIDE_PUBLIC'
        """, nativeQuery = true)
    int clearLinkedPublicActivityObjections(@Param("accountId") long accountId);

    /**
     * Forgets that the upgrade hid this account only because it never answered: from now on its value
     * is its own choice, which a rollback of that upgrade must not overwrite.
     */
    @Modifying
    @Query(
            value = "DELETE FROM account_public_activity_hidden_by_default WHERE account_id = :accountId",
            nativeQuery = true)
    int forgetPublicActivityHiddenByDefault(@Param("accountId") long accountId);

    @Override
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRestoreNotices$RestoreNoticeState(
            a.createdAt, a.restoreNoticeDismissedAt)
        FROM Account a WHERE a.id = :accountId
        """)
    Optional<RestoreNoticeState> findRestoreNoticeState(@Param("accountId") long accountId);

    @Override
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Account a SET a.restoreNoticeDismissedAt = :restoredAt
        WHERE a.id = :accountId
          AND a.status NOT IN (de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETING,
                               de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETED)
        """)
    int dismissRestoreNotice(@Param("accountId") long accountId, @Param("restoredAt") Instant restoredAt);

    List<Account> findAllByIdInAndStatusNot(Collection<Long> ids, Account.Status status);

    @Query("""
        SELECT a.id FROM Account a
         WHERE a.appRole = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole.APP_ADMIN
           AND a.status = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.ACTIVE
           AND a.primaryEmail IS NOT NULL AND a.primaryEmailVerifiedAt IS NOT NULL
         ORDER BY a.id
        """)
    List<Long> findActiveVerifiedAdministratorIds();

    @Query("""
        SELECT a.primaryEmail FROM Account a
         WHERE a.id = :accountId
           AND a.appRole = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole.APP_ADMIN
           AND a.status = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.ACTIVE
           AND a.primaryEmail IS NOT NULL AND a.primaryEmailVerifiedAt IS NOT NULL
        """)
    Optional<String> findActiveVerifiedAdministratorEmail(@Param("accountId") long accountId);

    /**
     * Ids of accounts that are still {@code DELETING}, after {@code afterId} in id order. Paged so a large erasure
     * backlog is purged one bounded page at a time, and keyed so an account that cannot be purged yet never hides the
     * ones after it. Backs the hourly retry of {@code AccountHardDeleteSweeper}.
     */
    @Query("""
        SELECT a.id
          FROM Account a
         WHERE a.status = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETING
           AND a.id > :afterId
         ORDER BY a.id
        """)
    List<Long> findDeleting(@Param("afterId") long afterId, Pageable pageable);

    /**
     * Resolve an account by {@code primary_email} — dev-login only ({@code DevLoginService}, for
     * idempotent repeat logins). The production login path NEVER resolves by email (nOAuth defence
     * — email is forensic-only). Accounts can have the same unverified address, so the oldest one answers.
     */
    @Query("SELECT a FROM Account a WHERE a.primaryEmail = :primaryEmail ORDER BY a.id LIMIT 1")
    Optional<Account> findByPrimaryEmail(@Param("primaryEmail") String primaryEmail);

    /** Only a verified address is reserved, as {@code uq_account_verified_email_active} does. */
    boolean existsByPrimaryEmailIgnoreCaseAndPrimaryEmailVerifiedAtIsNotNull(String primaryEmail);

    /** An unassigned contact email has no row to lock. */
    @Query(
            value =
                    "SELECT count(pg_advisory_xact_lock(hashtextextended('account-contact-email:' || lower(CAST(:email AS text)),0)))",
            nativeQuery = true)
    long lockContactEmail(@Param("email") String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") Long id);

    /**
     * The account's status, with the row share-locked for the rest of the transaction. Every token
     * issuance takes this lock, and account-wide revocation takes the conflicting {@link
     * #lockStatusForUpdate}, so a revocation that commits is never outlived by a token minted
     * concurrently. Scalar and native, so it never hands back a stale managed entity.
     */
    @Query(value = "SELECT status FROM account WHERE id = :id FOR SHARE", nativeQuery = true)
    Optional<String> lockStatusForShare(@Param("id") Long id);

    /**
     * The authorization generation of an active account, share-locked without waiting: a row that a writer holds is
     * skipped, with no error, so the caller's transaction stays usable. Conflicts with {@link #lockStatusForUpdate},
     * which every status change takes first, and with any other write of the row.
     */
    @Query(
            value = "SELECT authority_generation FROM account WHERE id = :id AND status = 'ACTIVE'"
                    + " FOR SHARE SKIP LOCKED",
            nativeQuery = true)
    Optional<Long> lockActiveAuthorityGeneration(@Param("id") long id);

    /**
     * An administrator's erasure: {@code DELETING} at the transaction time unless the account is deleted. The statement
     * does not flush, so the privacy caller's pending writes keep their place in its lock order.
     */
    @Modifying
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(value = """
            UPDATE account SET status = 'DELETING', deleted_at = CURRENT_TIMESTAMP, version = version + 1
            WHERE id = :id AND status <> 'DELETED'
            """, nativeQuery = true)
    int startErasure(@Param("id") long id);

    /**
     * A direct purge or a restored erasure: {@code DELETING} unless the account is deleting or deleted, with an earlier
     * deletion time kept. It does not flush, as {@link #startErasure} does not.
     */
    @Modifying
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(value = """
            UPDATE account SET status = 'DELETING', deleted_at = COALESCE(deleted_at, CURRENT_TIMESTAMP),
                version = version + 1
            WHERE id = :id AND status NOT IN ('DELETING', 'DELETED')
            """, nativeQuery = true)
    int startErasureOnce(@Param("id") long id);

    /** The authorization generation of an active account, without a lock. */
    @Query(value = "SELECT authority_generation FROM account WHERE id = :id AND status = 'ACTIVE'", nativeQuery = true)
    Optional<Long> findActiveAuthorityGeneration(@Param("id") long id);

    /** Whether the account is active, without a lock: it tells a skipped row from a missing one. */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM account WHERE id = :id AND status = 'ACTIVE')", nativeQuery = true)
    boolean isActive(@Param("id") long id);

    /** The instance role of an active account, from the row and never from a managed {@link Account}. */
    @Query("""
        SELECT a.appRole FROM Account a
        WHERE a.id = :id AND a.status = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.ACTIVE
        """)
    Optional<Account.AppRole> findActiveInstanceRole(@Param("id") long id);

    /**
     * The consent fields as the row holds them: a projection reads the columns, never an {@link Account} that the
     * persistence context already holds.
     */
    @Query("""
        SELECT a.status AS status, a.aiChoice AS aiChoice, a.aiPersonalScopeAt AS aiPersonalScopeAt
        FROM Account a WHERE a.id = :id
        """)
    Optional<ConsentRow> findCommittedConsent(@Param("id") long id);

    interface ConsentRow {
        Account.Status getStatus();

        @Nullable
        AiChoice getAiChoice();

        @Nullable
        Instant getAiPersonalScopeAt();
    }

    /**
     * Status changes conflict with issuance share locks but allow audit foreign-key key-share locks.
     */
    @Query(value = "SELECT status FROM account WHERE id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<String> lockStatusForUpdate(@Param("id") Long id);

    /**
     * What a token is minted from, read from the row as it stands once share-locked: status and
     * instance role. Native and projected, so a managed {@link Account} loaded
     * earlier in the transaction can never supply a stale role or status.
     */
    interface IssuanceAuthority {
        String getStatus();

        String getAppRole();
    }

    @Query(
            value = "SELECT status AS \"status\", app_role AS \"appRole\" FROM account WHERE id = :id FOR SHARE",
            nativeQuery = true)
    Optional<IssuanceAuthority> lockAuthorityForShare(@Param("id") Long id);

    /** The instance role of an active account, share-locked. The row of any other account stays unlocked. */
    @Query(value = "SELECT app_role FROM account WHERE id = :id AND status = 'ACTIVE' FOR SHARE", nativeQuery = true)
    Optional<String> lockActiveRoleForShare(@Param("id") long id);

    interface AccountStatusRow {
        Long getId();

        String getStatus();
    }

    /** Status per account as last committed, for a cohort read; takes no lock. */
    @Query(value = "SELECT id AS \"id\", status AS \"status\" FROM account WHERE id IN (:ids)", nativeQuery = true)
    List<AccountStatusRow> findStatuses(@Param("ids") Collection<Long> ids);

    /**
     * {@link #findStatuses} with every row share-locked in id order, so two cohort locks never wait on
     * each other in opposite orders. Conflicts with {@link #findByIdForUpdate}, which every consent
     * write takes first, and with {@link #lockStatusForUpdate}, which account purge takes first.
     */
    @Query(
            value = "SELECT id AS \"id\", status AS \"status\" FROM account WHERE id IN (:ids) ORDER BY id FOR SHARE",
            nativeQuery = true)
    List<AccountStatusRow> lockStatusesForShare(@Param("ids") Collection<Long> ids);

    /** As {@link #lockStatusForShare}, or nothing while another transaction holds the row against it. */
    @Query(value = "SELECT status FROM account WHERE id = :id FOR SHARE SKIP LOCKED", nativeQuery = true)
    Optional<String> tryLockStatusForShare(@Param("id") long id);

    interface StandingRow {
        long getId();

        Account.Status getStatus();

        @Nullable
        AiChoice getAiChoice();
    }

    /** Status and AI choice per account as last committed, never as a cached entity holds them; takes no lock. */
    @Query(
            value =
                    "SELECT id AS \"id\", status AS \"status\", ai_choice AS \"aiChoice\" FROM account WHERE id IN (:ids)",
            nativeQuery = true)
    List<StandingRow> findStandings(@Param("ids") Collection<Long> ids);

    /** {@link #findStandings} with every row share-locked in id order. It skips a row that another transaction holds. */
    @Query(
            value =
                    "SELECT id AS \"id\", status AS \"status\", ai_choice AS \"aiChoice\" FROM account WHERE id IN (:ids)"
                            + " ORDER BY id FOR SHARE SKIP LOCKED",
            nativeQuery = true)
    List<StandingRow> tryLockStandingsForShare(@Param("ids") Collection<Long> ids);

    /** Share-locks the account for a token issuance; whether it may be issued one. */
    default boolean lockForIssuance(Long id) {
        return lockStatusForShare(id).map(Account.Status.ACTIVE.name()::equals).orElse(false);
    }

    /**
     * PostgreSQL rechecks the predicate after a wait. An admin who lost the role or was blocked drops out,
     * but the target stays locked even if its role or status changed. A new admin outside this statement's
     * snapshot can only make the last-admin check conservative.
     */
    @Query(value = """
        SELECT id FROM account
        WHERE id = :targetId OR (app_role = 'APP_ADMIN' AND status = 'ACTIVE')
        ORDER BY id FOR NO KEY UPDATE
        """, nativeQuery = true)
    List<Long> lockTargetAndActiveAdmins(@Param("targetId") long targetId);

    /**
     * Break-glass first-admin promotion (backs {@code POST /auth/bootstrap-admin}). Promotes the
     * given account to {@code APP_ADMIN} in a single atomic statement, but ONLY while no ACTIVE
     * {@code APP_ADMIN} exists — so it self-disables the instant a real admin appears (the {@code
     * NOT EXISTS} is the gate). Returns the number of rows updated: {@code 1} on success, {@code 0}
     * if an admin already exists or the account is already {@code APP_ADMIN}.
     *
     * <p><b>Concurrency:</b> the single statement removes the read-modify-write count TOCTOU within
     * a node, but under READ COMMITTED the {@code NOT EXISTS} subquery takes no predicate lock on
     * the (empty) admin set, so two concurrent break-glass calls promoting DIFFERENT accounts can
     * both see {@code NOT EXISTS} as true and each promote one — yielding two simultaneous
     * first-admins. That is acceptable for this one-time operator-gated path (the demotion guard at
     * {@link #lockTargetAndActiveAdmins} still serializes demotions); it is NOT
     * a hard single-winner gate.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Account a
           SET a.appRole = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole.APP_ADMIN
         WHERE a.id = :id
           AND a.appRole <> de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole.APP_ADMIN
           AND NOT EXISTS (
               SELECT 1 FROM Account b
                WHERE b.appRole = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole.APP_ADMIN
                  AND b.status = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.ACTIVE
           )
        """)
    int promoteToFirstAdminIfNoneExists(@Param("id") Long id);
}
