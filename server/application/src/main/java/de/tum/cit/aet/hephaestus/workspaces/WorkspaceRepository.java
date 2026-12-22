package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure.DueErasure;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
@WorkspaceAgnostic("Workspace is the tenant root - queries manage workspaces themselves")
public interface WorkspaceRepository extends JpaRepository<Workspace, Long> {

    // A replay can repeat after a failed recovery. Union preserves earlier reservations in either replay order.
    @Modifying
    @Query(value = """
        UPDATE workspace SET recovered_research_periods = CAST(
            CAST(COALESCE(recovered_research_periods, '{}') AS datemultirange)
            + datemultirange(daterange(CAST(:first AS date), CAST(:until AS date), '[)')) AS text)
        WHERE id = :workspaceId
        """, nativeQuery = true)
    void reserveResearchDays(
            @Param("workspaceId") long workspaceId,
            @Param("first") @Nullable LocalDate first,
            @Param("until") LocalDate until);

    @Modifying
    @Query(value = """
        UPDATE workspace SET recovered_research_periods = CAST(
            CAST(recovered_research_periods AS datemultirange)
            - datemultirange(daterange(CAST(:first AS date), CAST(:until AS date), '[)')) AS text)
        WHERE id = :workspaceId AND CAST(recovered_research_periods AS datemultirange)
            @> daterange(CAST(:first AS date), CAST(:until AS date), '[)')
        """, nativeQuery = true)
    int releaseResearchDays(
            @Param("workspaceId") long workspaceId,
            @Param("first") @Nullable LocalDate first,
            @Param("until") LocalDate until);

    @Query(value = """
        SELECT w.id AS "workspaceId", lower(period) AS "firstDay", upper(period) AS "untilDay"
        FROM workspace w, unnest(CAST(w.recovered_research_periods AS datemultirange)) AS period
        ORDER BY w.id, period
        """, nativeQuery = true)
    List<RecoveredResearchPeriod> findRecoveredResearchPeriods();

    interface RecoveredResearchPeriod {
        long getWorkspaceId();

        @Nullable
        LocalDate getFirstDay();

        LocalDate getUntilDay();
    }

    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM workspace WHERE id = :workspaceId
            AND CAST(recovered_research_periods AS datemultirange)
                && daterange(CAST(:first AS date), CAST(:until AS date), '[)'))
        """, nativeQuery = true)
    boolean overlapsRecoveredResearchPeriods(
            @Param("workspaceId") long workspaceId, @Param("first") LocalDate first, @Param("until") LocalDate until);

    @Query("SELECT w.supportResources FROM Workspace w WHERE w.id = :id")
    Optional<String> findSupportResources(@Param("id") long id);

    /** A replacement source connection has an initial roster of its own. */
    @Query(value = """
            SELECT w.members_synced_at IS NULL OR EXISTS (
                SELECT 1 FROM connection c WHERE c.workspace_id = w.id
                  AND c.kind IN ('GITHUB', 'GITLAB') AND c.state IN ('ACTIVE', 'SUSPENDED')
                  AND c.created_at > w.members_synced_at)
            FROM workspace w WHERE w.id = :workspaceId
            """, nativeQuery = true)
    boolean isInitialMemberImport(@Param("workspaceId") long workspaceId);

    /** The workspace's authorization generation as committed now, never as a cached entity holds it. */
    @Query(value = "SELECT authority_generation FROM workspace WHERE id = :workspaceId", nativeQuery = true)
    Optional<Long> findAuthorityGeneration(@Param("workspaceId") long workspaceId);

    /** Whether the workspace has the team mentor on, as committed now, never as a cached entity holds it. */
    @Query(value = "SELECT team_mentor_enabled FROM workspace WHERE id = :workspaceId", nativeQuery = true)
    Optional<Boolean> findTeamMentorEnabled(@Param("workspaceId") long workspaceId);

    /**
     * The generation of an active workspace, share-locked without waiting: a row that a writer holds is skipped, with
     * no error, so the caller's transaction stays usable. It reads only this row, so the caller's next statement sees
     * every narrowing that committed before the lock.
     */
    @Query(
            value = "SELECT authority_generation FROM workspace WHERE id = :workspaceId AND status = 'ACTIVE'"
                    + " FOR SHARE SKIP LOCKED",
            nativeQuery = true)
    Optional<Long> lockActiveAuthorityGeneration(@Param("workspaceId") long workspaceId);

    /** Whether the workspace is active, without a lock: it tells a skipped row from a missing one. */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM workspace WHERE id = :workspaceId AND status = 'ACTIVE')",
            nativeQuery = true)
    boolean isActive(@Param("workspaceId") long workspaceId);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery$WorkspaceView(
            w.workspaceSlug, w.displayName)
        FROM Workspace w
        WHERE w.id = :id
          AND w.status <> de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.PURGED
        """)
    Optional<AccountMembershipQuery.WorkspaceView> findNotificationViewById(@Param("id") long id);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.WorkspaceListData(
            w.id, w.workspaceSlug, w.displayName, w.status, w.closingAt, w.eraseAfter, w.accountLogin,
            w.createdAt,
            w.features.practicesEnabled, w.publicActivityEnabled)
        FROM Workspace w
        WHERE w.id IN :ids
        """)
    List<WorkspaceListData> findListDataByIds(@Param("ids") Collection<Long> ids);

    @Query("SELECT w.reviewSettings.reviewScopePeople FROM Workspace w WHERE w.id = :id")
    Optional<ReviewScopeMode> findReviewScopePeople(@Param("id") long id);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.WorkspaceIdData(w.id)
        FROM Workspace w
        WHERE w.workspaceSlug = :slug
          AND w.kind = de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind.TEAM
          AND w.status = de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.ACTIVE
        """)
    Optional<WorkspaceIdData> findActiveIdBySlug(@Param("slug") String slug);

    /** Serialize the before-snapshot and update so concurrent admin changes cannot revert fields or misstate the audit trail. */
    @WorkspaceAgnostic("Locking read of the tenant root itself, by its own id")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("SELECT w FROM Workspace w WHERE w.id = :id")
    Optional<Workspace> findByIdForUpdate(@Param("id") Long id);

    /** Check the stored status in the locking query even when the caller already loaded this workspace. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("""
        SELECT w FROM Workspace w WHERE w.id = :workspaceId
          AND w.status <> de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.PURGED
        """)
    Optional<Workspace> findUnpurgedByIdForUpdate(@Param("workspaceId") long workspaceId);

    /**
     * Lock a team workspace by slug in one query; a separate lookup could return stale managed state on the locking
     * read.
     */
    @WorkspaceAgnostic("Locking read of the tenant root itself, by its own slug")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query(
            "SELECT w FROM Workspace w WHERE w.workspaceSlug = :slug AND w.kind = de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind.TEAM")
    Optional<Workspace> findByWorkspaceSlugForUpdate(@Param("slug") String slug);

    /**
     * Reverse-lookup a workspace by its GitHub App installation id, through the {@code Connection}
     * whose {@code kind='GITHUB'} and {@code instance_key=installationId}. At most one connection
     * holds an installation ({@code uq_connection_one_github_installation}); uninstalled ones stay
     * as history, so the holder wins and otherwise the latest to have held it — which a provider
     * uninstall that follows a disconnect still finds.
     */
    default Optional<Workspace> findByInstallationId(Long installationId) {
        if (installationId == null) {
            return Optional.empty();
        }
        return findWorkspaceIdsByGitHubInstallationInstanceKey(installationId.toString()).stream()
                .findFirst()
                .flatMap(this::findById);
    }

    default Optional<Workspace> findByInstallationIdForUpdate(Long installationId) {
        if (installationId == null) {
            return Optional.empty();
        }
        return findWorkspaceIdsByGitHubInstallationInstanceKey(installationId.toString()).stream()
                .findFirst()
                .flatMap(this::findByIdForUpdate);
    }

    default Optional<Workspace> findActiveByInstallationIdForUpdate(Long installationId) {
        return findByInstallationIdForUpdate(installationId)
                .filter(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE);
    }

    @Query("""
        SELECT c.workspace.id
        FROM Connection c
        WHERE c.kind = de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.GITHUB
          AND c.instanceKey = :instanceKey
        ORDER BY CASE
                   WHEN c.state = de.tum.cit.aet.hephaestus.connections.spi.IntegrationState.UNINSTALLED THEN 1
                   ELSE 0
                 END,
                 c.id DESC
        """)
    List<Long> findWorkspaceIdsByGitHubInstallationInstanceKey(@Param("instanceKey") String instanceKey);

    Optional<Workspace> findByRepositoriesToMonitor_NameWithOwner(String nameWithOwner);

    Optional<Workspace> findByOrganizationId(Long organizationId);

    /** At most one workspace binds an organization ({@code uc_workspaceorganization_id_col}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("SELECT w FROM Workspace w WHERE w.organizationId = :organizationId")
    Optional<Workspace> findByOrganizationIdForUpdate(@Param("organizationId") Long organizationId);

    /**
     * The workspace's group and repository selection as stored. A scalar projection, so it is read
     * from the database even when this transaction already manages a Workspace loaded before a lock
     * was taken.
     */
    @Query("SELECT w.accountLogin AS accountLogin, w.repositorySelection AS repositorySelection"
            + " FROM Workspace w WHERE w.id = :id")
    Optional<MonitorPolicy> findMonitorPolicy(@Param("id") Long id);

    interface MonitorPolicy {
        String getAccountLogin();

        @Nullable
        RepositorySelection getRepositorySelection();
    }

    @Query(
            "SELECT w FROM Workspace w WHERE lower(w.accountLogin) = lower(:login) AND w.kind = de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind.TEAM")
    Optional<Workspace> findByAccountLoginIgnoreCase(@Param("login") String login);

    @Query(
            "SELECT w FROM Workspace w WHERE lower(w.accountLogin) = lower(:login) AND w.kind = de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind.TEAM")
    List<Workspace> findAllByAccountLoginIgnoreCase(@Param("login") String login);

    /**
     * The team workspace with this slug. A personal space has a slug too, but only {@link #findAnyKindByWorkspaceSlug}
     * finds it, so no other path into a workspace reaches one.
     */
    @Query(
            "SELECT w FROM Workspace w WHERE w.workspaceSlug = :slug AND w.kind = de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind.TEAM")
    Optional<Workspace> findByWorkspaceSlug(@Param("slug") String workspaceSlug);

    /**
     * The workspace of any kind with this slug, for the request filter alone: it admits only the owner to a personal
     * space. {@code WorkspaceKindArchitectureTest} keeps every other caller away.
     */
    @Query("SELECT w FROM Workspace w WHERE w.workspaceSlug = :slug")
    Optional<Workspace> findAnyKindByWorkspaceSlug(@Param("slug") String workspaceSlug);

    boolean existsByWorkspaceSlug(String workspaceSlug);

    boolean existsByOrganizationId(Long organizationId);

    boolean existsByIdAndOrganizationId(Long id, Long organizationId);

    /**
     * Org-tier orphan check for the SCM mirror eraser: how many workspaces OTHER than {@code
     * excludedWorkspaceId} are still bound to this organization and not already purged. A non-zero
     * count would mean another tenant still holds a lawful basis for the org-tier mirror ({@code
     * team}, {@code team_membership}, {@code organization_membership}), so it must survive the
     * erasing workspace.
     *
     * <p><b>Defensive only.</b> Unlike {@code repository}, which many workspaces genuinely share,
     * the organization binding is exclusive: {@code Workspace.organizationId} is a
     * {@code @OneToOne} over a {@code unique = true} {@code organization_id} column, so an
     * organization backs at most one workspace and this count is always 0 in production. It is kept
     * so the SCM mirror eraser stays correct if that 1:1 mapping is ever relaxed.
     */
    @Query("""
        SELECT COUNT(w) FROM Workspace w
        WHERE w.organizationId = :organizationId
          AND w.id <> :excludedWorkspaceId
          AND w.status <> de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.PURGED
        """)
    long countOtherActiveWorkspacesForOrganization(
            @Param("organizationId") Long organizationId, @Param("excludedWorkspaceId") Long excludedWorkspaceId);

    List<Workspace> findByStatus(Workspace.WorkspaceStatus status);

    @Query("SELECT w.id FROM Workspace w")
    List<Long> findIds();

    @Query("SELECT w.id FROM Workspace w WHERE w.status = :status ORDER BY w.id")
    List<Long> findIdsByStatus(@Param("status") Workspace.WorkspaceStatus status);

    @Query("SELECT w.id FROM Workspace w WHERE w.status = :status AND w.kind = :kind ORDER BY w.id")
    List<Long> findIdsByStatusAndKind(
            @Param("status") Workspace.WorkspaceStatus status, @Param("kind") WorkspaceKind kind);

    @Query("""
        SELECT w FROM Workspace w WHERE w.workspaceSlug = :slug AND w.publicActivityEnabled = true
            AND w.kind = de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind.TEAM
            AND w.status = de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.ACTIVE
        """)
    Optional<Workspace> findPublicActivityWorkspace(@Param("slug") String slug);

    boolean existsByKind(WorkspaceKind kind);

    Optional<Workspace> findFirstByKindOrderByIdAsc(WorkspaceKind kind);

    List<Workspace> findAllByKind(WorkspaceKind kind);

    List<Workspace> findByStatusAndKind(Workspace.WorkspaceStatus status, WorkspaceKind kind);

    @Query("SELECT w.id FROM Workspace w WHERE w.personalAccountId = :accountId")
    Optional<Long> findPersonalSpaceId(@Param("accountId") long accountId);

    /** The workspace's status, share-locked: a status change or a delete waits for the caller ({@code holdActive}). */
    @Query(value = "SELECT status FROM workspace WHERE id = :id FOR SHARE", nativeQuery = true)
    Optional<String> lockStatusForShare(@Param("id") long id);

    /**
     * Locks the workspaces of the accounts' memberships in id order, as a membership change does, before any of their
     * rows ({@code MembershipAbsorptionContributor}).
     */
    @WorkspaceAgnostic("A verified absorption changes the memberships of one person across workspaces")
    @Query(
            value = "SELECT id FROM workspace WHERE id IN (SELECT workspace_id FROM membership WHERE account_id IN"
                    + " (:accounts)) ORDER BY id FOR NO KEY UPDATE",
            nativeQuery = true)
    List<Long> lockForMembershipChangeOf(@Param("accounts") Collection<Long> accounts);

    /** Share-locks the workspaces in id order ({@code holdForErasure}). */
    @Query(value = "SELECT id FROM workspace WHERE id IN (:ids) ORDER BY id FOR SHARE", nativeQuery = true)
    List<Long> lockIdsForShare(@Param("ids") Collection<Long> ids);

    /** Share-locks, in id order, the team workspaces with a membership row of the account, ended or not. */
    @WorkspaceAgnostic("An erasure step holds the workspaces of the administrator who authorized it")
    @Query(
            value = "SELECT id FROM workspace WHERE kind <> 'PERSONAL' AND id IN (SELECT workspace_id FROM membership"
                    + " WHERE account_id = :account) ORDER BY id FOR SHARE",
            nativeQuery = true)
    List<Long> lockTeamWorkspacesForShareOf(@Param("account") long account);

    /** As {@link #lockStatusForShare}, or nothing while another transaction holds the row against it. */
    @Query(value = "SELECT status FROM workspace WHERE id = :id FOR SHARE SKIP LOCKED", nativeQuery = true)
    Optional<String> lockStatusForShareOrSkip(@Param("id") long id);

    /** A personal space's id and address. */
    interface PersonalSpaceRow {
        long getId();

        String getSlug();
    }

    /** Locks the account's personal space for its erasure ({@link WorkspaceLifecycleService#erasePersonalSpace}). */
    @Query(
            value = "SELECT id, slug FROM workspace WHERE personal_account_id = :accountId FOR UPDATE",
            nativeQuery = true)
    Optional<PersonalSpaceRow> lockPersonalSpace(@Param("accountId") long accountId);

    /** Suspends a personal space: the request filter and the run claim admit only an active workspace. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value =
                    "UPDATE workspace SET status = 'SUSPENDED' WHERE id = :id AND kind = 'PERSONAL' AND status = 'ACTIVE'",
            nativeQuery = true)
    int suspendPersonalSpace(@Param("id") long id);

    /** Ends a personal space once its cleanup owners removed what lives in it. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM workspace WHERE id = :id AND kind = 'PERSONAL'", nativeQuery = true)
    int deletePersonalSpace(@Param("id") long id);

    /** Closed workspaces whose erasure date has passed, by erasure date. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure$DueErasure(
            w.id,
            CASE WHEN w.accountType = de.tum.cit.aet.hephaestus.workspaces.AccountType.ORG THEN w.organizationId END)
        FROM Workspace w
        WHERE w.status = de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.SUSPENDED
          AND w.closingAt IS NOT NULL
          AND w.eraseAfter <= :now
        ORDER BY w.eraseAfter, w.id
        """)
    List<DueErasure> findDueForErasure(@Param("now") Instant now);

    /** The earliest erasure date of a closed workspace, passed or not. */
    @Query("""
        SELECT MIN(w.eraseAfter) FROM Workspace w
        WHERE w.status = de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.SUSPENDED
          AND w.closingAt IS NOT NULL
        """)
    Optional<Instant> findEarliestErasureDate();
}
