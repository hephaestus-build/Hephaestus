package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("Singleton instance-wide settings row (id = 1) — no tenant dimension exists")
interface InstanceSettingsRepository extends JpaRepository<InstanceSettings, Long> {
    /** The singleton row under a write lock, for a short change of the public usage page. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InstanceSettings s WHERE s.id = :id")
    Optional<InstanceSettings> lockById(@Param("id") long id);

    /**
     * The lock that releases of the public usage page take in turn across replicas, until their transaction ends. It is
     * not the settings row, so a long release never holds back the silent-mode brake, the switch or a withdrawal.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext('hephaestus.public-usage'))", nativeQuery = true)
    int lockPublicUsage();

    /** The saved switch of the public usage page, or null when no admin saved one; a plain read of one column. */
    @Query(value = "SELECT public_usage_allowed FROM instance_settings WHERE id = 1", nativeQuery = true)
    @Nullable
    Boolean readPublicUsageAllowed();

    /** The saved switch of the public usage page and the revision of the row. */
    interface PublicUsageSwitch {
        long getVersion();

        @Nullable
        Boolean getPublicUsageAllowed();
    }

    /** The switch and the revision, read from the database and not from the session's cached row. */
    @Query(
            value = "SELECT version AS \"version\", public_usage_allowed AS \"publicUsageAllowed\""
                    + " FROM instance_settings WHERE id = 1",
            nativeQuery = true)
    Optional<PublicUsageSwitch> readPublicUsageSwitch();

    /**
     * The switch and the revision under a share lock that the transaction holds until it ends. A change in progress
     * is waited for and its result read; a change that starts after it waits for the commit.
     */
    @Query(
            value = "SELECT version AS \"version\", public_usage_allowed AS \"publicUsageAllowed\""
                    + " FROM instance_settings WHERE id = 1 FOR SHARE",
            nativeQuery = true)
    Optional<PublicUsageSwitch> readPublicUsageSwitchForShare();

    /**
     * The notice of the last restore for this account, or empty when the instance was never restored or the account was
     * created after the restore (ADR 0140 decision 8).
     */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.operations.settings.RestoreNoticeRow(
                s.restoredAt, s.restorePoint, a.restoreNoticeDismissedAt)
            FROM InstanceSettings s, Account a
            WHERE s.id = 1 AND a.id = :accountId AND s.restoredAt IS NOT NULL AND a.createdAt <= s.restoredAt
            """)
    Optional<RestoreNoticeRow> findRestoreNotice(@Param("accountId") long accountId);

    /**
     * Dismisses the notice of the restore at {@code restoredAt}; a stale value dismisses nothing. An account that is
     * being erased dismisses nothing, so the purge's cleared value is never written back.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Account a SET a.restoreNoticeDismissedAt = :restoredAt
            WHERE a.id = :accountId
              AND a.status NOT IN (de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETING,
                                   de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETED)
              AND :restoredAt = (SELECT s.restoredAt FROM InstanceSettings s WHERE s.id = 1)
            """)
    int dismissRestoreNotice(@Param("accountId") long accountId, @Param("restoredAt") Instant restoredAt);

    @Query(
            value = "SELECT COALESCE((SELECT silent_mode_engaged FROM instance_settings WHERE id = 1), TRUE)",
            nativeQuery = true)
    boolean readSilentModeEngaged();

    /** What decides whether Hephaestus may change something at a provider. */
    interface ProviderChanges {
        boolean getHeld();

        @Nullable
        String getPublicAddress();

        /** Whether an instance admin confirmed an address. A backup carries this too, so alone it proves nothing. */
        boolean getConfirmed();
    }

    @Query(
            value = "SELECT provider_changes_held AS \"held\", public_address AS \"publicAddress\","
                    + " public_address_confirmed_at IS NOT NULL AS \"confirmed\""
                    + " FROM instance_settings WHERE id = 1",
            nativeQuery = true)
    Optional<ProviderChanges> readProviderChanges();

    /**
     * Stores the address that a recorded webhook showed, only while none is stored and no hold is set. The first of two
     * decisions at once stands.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE instance_settings SET public_address = :address, version = version + 1"
                    + " WHERE id = 1 AND public_address IS NULL AND NOT provider_changes_held",
            nativeQuery = true)
    int storePublicAddressIfMissing(@Param("address") String address);

    /**
     * {@link #storePublicAddressIfMissing} for a server that starts: also only while no connection has a recorded
     * webhook, because a webhook shows the address that the database belongs to.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE instance_settings SET public_address = :address, version = version + 1"
                    + " WHERE id = 1 AND public_address IS NULL AND NOT provider_changes_held"
                    + " AND NOT public.connection_webhook_recorded()",
            nativeQuery = true)
    int storePublicAddressIfMissingWithoutWebhooks(@Param("address") String address);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE instance_settings SET provider_changes_held = TRUE, version = version + 1"
                    + " WHERE id = 1 AND public_address IS NULL AND NOT provider_changes_held",
            nativeQuery = true)
    int holdProviderChangesIfAddressMissing();

    @Modifying
    @Query(
            value = "INSERT INTO instance_settings (id, silent_mode_engaged, version) VALUES (1, TRUE, 0) "
                    + "ON CONFLICT (id) DO NOTHING",
            nativeQuery = true)
    int insertFailSafeSingletonIfMissing();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    "UPDATE instance_settings SET silent_mode_engaged = TRUE, silent_mode_reason = :reason, "
                            + "silent_mode_changed_at = :changedAt, silent_mode_changed_by_account_id = :actor, version = version + 1 WHERE id = 1",
            nativeQuery = true)
    int engageSilentMode(
            @Param("reason") @Nullable String reason,
            @Param("changedAt") Instant changedAt,
            @Param("actor") @Nullable Long actor);
}
