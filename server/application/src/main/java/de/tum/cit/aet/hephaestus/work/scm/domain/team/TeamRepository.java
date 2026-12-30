package de.tum.cit.aet.hephaestus.work.scm.domain.team;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Teams are shared mirror rows with no {@code workspace_id} (ADR 0077). A login is never a key: a provider can give it to
 * another organization. The tenancy check accepts a query with an id, with {@code provider_id} or with a bound
 * workspace. The marker on the type opens no bypass, so any other query needs its own (ADR 0084).
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface TeamRepository extends JpaRepository<Team, Long> {
    @Query("""
        SELECT count(s) > 0 FROM WorkspaceTeamSettings s JOIN s.team t
        WHERE s.id.workspaceId = :workspaceId AND t.organization.id = :organizationId
          AND t.providerId = :providerId AND t.nativeId = :nativeId AND s.hidden
        """)
    boolean isHiddenRoot(long workspaceId, long organizationId, long providerId, long nativeId);

    @WorkspaceAgnostic("The group sync replaces the inherited members of one shared mirror team that it just read")
    @Modifying
    @Query(value = "DELETE FROM team_inherited_member WHERE team_id = :teamId", nativeQuery = true)
    void clearInherited(long teamId);

    @Modifying
    @Query(value = """
        INSERT INTO team_inherited_member (team_id, user_id, native_role, granted_by_group_id, expires_at)
        VALUES (:teamId, :userId, :nativeRole, CAST(:grantedBy AS bigint), CAST(:expiresAt AS timestamptz))
        ON CONFLICT (team_id, user_id) DO UPDATE SET native_role = EXCLUDED.native_role,
            granted_by_group_id = EXCLUDED.granted_by_group_id, expires_at = EXCLUDED.expires_at
        """, nativeQuery = true)
    void insertInherited(
            long teamId, long userId, String nativeRole, @Nullable Long grantedBy, @Nullable Instant expiresAt);

    @EntityGraph(attributePaths = {"inheritedMembers", "inheritedMembers.user"})
    List<Team> findWithInheritedMembersByOrganizationIdAndProviderId(long organizationId, long providerId);

    Optional<Team> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    /**
     * Hold the slug that GitHub checked for this team until the grant commits.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<Team> findByNativeIdAndProviderIdAndSlugIgnoreCase(long nativeId, long providerId, String slug);

    /** The writer reads the row back in its own transaction before it fills in the provider's team details. */
    @Modifying
    @Query(value = """
        INSERT INTO team (native_id, provider_id, organization_id)
        VALUES (:nativeId, :providerId, :organizationId)
        ON CONFLICT (provider_id, native_id) DO NOTHING
        """, nativeQuery = true)
    void insertIfAbsent(
            @Param("nativeId") long nativeId,
            @Param("providerId") long providerId,
            @Param("organizationId") long organizationId);

    List<Team> findAllByNativeIdInAndProviderId(Collection<Long> nativeIds, Long providerId);

    /**
     * Every team of one organization, as entities, so that a delete reaches {@code team_membership} through
     * {@code Team}'s {@code CascadeType.REMOVE}.
     */
    List<Team> findAllByOrganizationIdAndProviderId(long organizationId, long providerId);

    /** Which of these teams another organization than {@code organizationId} holds. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamHolder(t.nativeId, o.id, o.nativeId)
        FROM Team t JOIN t.organization o
        WHERE t.providerId = :providerId AND t.nativeId IN :nativeIds AND o.id <> :organizationId
        """)
    List<TeamHolder> findHeldByAnotherOrganization(
            @Param("nativeIds") Collection<Long> nativeIds,
            @Param("providerId") long providerId,
            @Param("organizationId") long organizationId);

    /** Lock only the current holder of the exact key constrained by uk_team_organization_slug. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Team> findByOrganizationIdAndSlugAndProviderId(long organizationId, String slug, long providerId);

    /**
     * Names and slugs can be reused. Only the provider and native ID identify the row whose memberships and
     * repository permissions belong to this team. The caller has proof by ID that the team belongs to
     * {@code organization}, and holds the write transaction through the field updates.
     */
    default Team findOrCreateForWrite(long nativeId, Organization organization, @Nullable String slug) {
        long providerId = Objects.requireNonNull(organization.getProviderId());
        long organizationId = Objects.requireNonNull(organization.getId());
        Team team = findByNativeIdAndProviderId(nativeId, providerId).orElseGet(() -> {
            insertIfAbsent(nativeId, providerId, organizationId);
            return findByNativeIdAndProviderId(nativeId, providerId).orElseThrow();
        });

        String present = slug == null ? team.getSlug() : slug;
        if (present != null && !(team.belongsTo(organizationId) && present.equals(team.getSlug()))) {
            // Release the slug before the team takes it. A unique constraint failure aborts the transaction.
            findByOrganizationIdAndSlugAndProviderId(organizationId, present, providerId)
                    .filter(previous -> previous.getNativeId() != nativeId)
                    .ifPresent(previous -> {
                        previous.setSlug("RENAMED_" + previous.getId());
                        saveAndFlush(previous);
                    });
            team.setSlug(present);
        }
        team.setOrganization(organization);
        return team;
    }

    /** A team without an organization can still have a parent, repository permission or review request. */
    @WorkspaceAgnostic("The provider and its stored organizations and repositories identify teams with no owner")
    @Query(value = """
        WITH RECURSIVE below AS (
            SELECT t.id FROM team t WHERE t.organization_id = ANY(CAST(:organizationIds AS bigint[]))
            UNION
            SELECT c.id FROM team c JOIN below b ON c.parent_id = b.id WHERE c.organization_id IS NULL
        ), held AS (
            SELECT r.id FROM repository r WHERE r.organization_id = ANY(CAST(:organizationIds AS bigint[]))
              OR r.id = ANY(CAST(:repositoryIds AS bigint[]))
        )
        SELECT t.id FROM team t WHERE t.organization_id IS NULL AND t.provider_id = :providerId AND (
            t.id IN (SELECT id FROM below)
            OR EXISTS (SELECT 1 FROM team_repository_permission p JOIN held h ON h.id = p.repository_id
                       WHERE p.team_id = t.id)
            OR EXISTS (SELECT 1 FROM pull_request_requested_team q JOIN issue i ON i.id = q.pull_request_id
                       JOIN held h ON h.id = i.repository_id WHERE q.team_id = t.id))
        """, nativeQuery = true)
    List<Long> findIdsWithoutOrganizationLinkedTo(long providerId, Long[] organizationIds, Long[] repositoryIds);

    /**
     * The IDs must not be empty: the tenancy check refuses the query without a key. The lock makes a sync that claims
     * one of these teams either finish first, and then the team is not listed, or wait.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Team> findAllByIdInAndOrganizationIsNull(Collection<Long> ids);

    /** Locks the teams, as {@link #findAllByIdInAndOrganizationIsNull} does. */
    @WorkspaceAgnostic("The daily deletion of teams without an organization covers the whole instance")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Team> findAllByOrganizationMissingSinceBefore(Instant before);

    /** The workspaces in which a person set something for the team. */
    @WorkspaceAgnostic(
            "The erasure and the daily deletion keep a team while any workspace that has settings for it can claim it")
    @Query(value = """
        SELECT workspace_id FROM workspace_team_settings WHERE team_id = :teamId
        UNION SELECT workspace_id FROM workspace_team_label_filter WHERE team_id = :teamId
        UNION SELECT workspace_id FROM workspace_team_repository_settings WHERE team_id = :teamId
        """, nativeQuery = true)
    List<Long> findWorkspaceIdsWithSettings(@Param("teamId") long teamId);

    /** A purge removes settings even for unclaimed teams whose last repository link is gone. */
    @Modifying
    @Query(value = """
        WITH unclaimed AS (
            SELECT id FROM team WHERE organization_id IS NULL
              AND (CAST(:teamIds AS bigint[]) IS NULL OR id = ANY(CAST(:teamIds AS bigint[])))
        ), labels AS (
            DELETE FROM workspace_team_label_filter
            WHERE workspace_id = :workspaceId AND team_id IN (SELECT id FROM unclaimed)
        ), repositories AS (
            DELETE FROM workspace_team_repository_settings
            WHERE workspace_id = :workspaceId AND team_id IN (SELECT id FROM unclaimed)
        )
        DELETE FROM workspace_team_settings
        WHERE workspace_id = :workspaceId AND team_id IN (SELECT id FROM unclaimed)
        """, nativeQuery = true)
    void deleteSettingsOfTeamsWithoutOrganization(long workspaceId, Long @Nullable [] teamIds);

    /**
     * Teams with their repository permissions. A team's memberships load in a second query
     * ({@link #findWithMembershipsByOrganizationIdAndProviderId}) in the same transaction: one fetch of both
     * collections returns a row for every pair of permission and membership.
     */
    @EntityGraph(attributePaths = {"organization", "repoPermissions", "repoPermissions.repository"})
    List<Team> findWithRepoPermissionsByOrganizationIdAndProviderId(long organizationId, long providerId);

    /** Teams with their memberships, for the teams that the permission query already loaded. */
    @EntityGraph(attributePaths = {"memberships", "memberships.user"})
    List<Team> findWithMembershipsByOrganizationIdAndProviderId(long organizationId, long providerId);

    @EntityGraph(attributePaths = {"organization", "repoPermissions", "repoPermissions.repository"})
    Optional<Team> findWithRepoPermissionsById(Long id);

    @EntityGraph(attributePaths = {"memberships", "memberships.user"})
    Optional<Team> findWithMembershipsById(Long id);
}
