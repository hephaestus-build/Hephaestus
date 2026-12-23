package de.tum.cit.aet.hephaestus.work.scm.domain.team;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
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
 * Teams are shared mirror rows with no {@code workspace_id} (ADR 0077). Every finder is keyed by an id or by
 * {@code provider_id}: an organization string alone matches same-named organizations on other providers.
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface TeamRepository extends JpaRepository<Team, Long> {
    Optional<Team> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    /**
     * Hold the slug that GitHub checked for this team until the grant commits. The stored organization is not
     * compared: it can have an earlier login after GitHub renames the organization.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<Team> findByNativeIdAndProviderIdAndSlugIgnoreCase(long nativeId, long providerId, String slug);

    /** The writer reads the row back in its own transaction before it fills in the provider's team details. */
    @Modifying
    @Query(value = """
        INSERT INTO team (native_id, provider_id, organization)
        VALUES (:nativeId, :providerId, :organization)
        ON CONFLICT (provider_id, native_id) DO NOTHING
        """, nativeQuery = true)
    void insertIfAbsent(
            @Param("nativeId") long nativeId,
            @Param("providerId") long providerId,
            @Param("organization") String organization);

    List<Team> findAllByNativeIdInAndProviderId(Collection<Long> nativeIds, Long providerId);

    /** Provider-scoped organization enumeration — matches the {@code (provider_id, organization)} key prefix. */
    List<Team> findAllByOrganizationIgnoreCaseAndProviderId(String organization, Long providerId);

    /** Lock only the current holder of the exact key constrained by uk_team_provider_organization_slug. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Team> findByOrganizationAndSlugAndProviderId(String organization, String slug, long providerId);

    /**
     * Names and slugs can be reused. Only the provider and native ID identify the row whose memberships and
     * repository permissions belong to this team. The caller holds the write transaction through the field updates.
     */
    default Team findOrCreateForWrite(long nativeId, long providerId, String organization, @Nullable String slug) {
        Team team = findByNativeIdAndProviderId(nativeId, providerId).orElseGet(() -> {
            insertIfAbsent(nativeId, providerId, organization);
            return findByNativeIdAndProviderId(nativeId, providerId).orElseThrow();
        });

        if (slug != null && !slug.equals(team.getSlug())) {
            if (team.getOrganization() != null) {
                // The constraint covers the stored organization, which can differ from the current login after a
                // rename.
                releaseSlug(nativeId, providerId, team.getOrganization(), slug);
            }
            team.setSlug(slug);
        }
        return team;
    }

    /** Stores the team below another organization path, in one change with its slug there. */
    default void moveForWrite(Team team, long providerId, String organization, @Nullable String slug) {
        if (slug != null) {
            releaseSlug(team.getNativeId(), providerId, organization, slug);
            team.setSlug(slug);
        }
        team.setOrganization(organization);
    }

    /** Stores each team below {@code from} below {@code to}. The team keeps its row and its slug. */
    default void moveAllForWrite(String from, String to, long providerId) {
        findAllByOrganizationIgnoreCaseAndProviderId(from, providerId).stream()
                .filter(team -> !to.equals(team.getOrganization()))
                .forEach(team -> moveForWrite(team, providerId, to, team.getSlug()));
    }

    /** Release a slug before another team takes it. A unique constraint failure aborts the transaction. */
    default void releaseSlug(long nativeId, long providerId, String organization, String slug) {
        findByOrganizationAndSlugAndProviderId(organization, slug, providerId)
                .filter(previous -> previous.getNativeId() != nativeId)
                .ifPresent(previous -> {
                    previous.setSlug("RENAMED_" + previous.getId());
                    saveAndFlush(previous);
                });
    }

    /**
     * Every team mirrored for one organization on one provider — the org-tier erase set used by
     * {@code workspace.ScmWorkspaceContentEraser} once no non-purged workspace is bound to that
     * organization any more. Provider-scoped so a same-named org on a second GitLab instance is not
     * swept up. Returns entities (not a bulk delete) so {@code Team}'s {@code CascadeType.REMOVE}
     * reaches {@code team_membership}.
     *
     * @param organization the organization login / root group path (case-insensitive)
     * @param providerId   the identity provider instance
     */
    List<Team> findByOrganizationIgnoreCaseAndProviderId(String organization, Long providerId);

    /**
     * Teams with their repository permissions. A team's memberships load in a second query
     * ({@link #findWithMembershipsByOrganizationIgnoreCaseAndProviderId}) in the same transaction: one fetch of both
     * collections returns a row for every pair of permission and membership.
     */
    @EntityGraph(attributePaths = {"repoPermissions", "repoPermissions.repository"})
    List<Team> findWithRepoPermissionsByOrganizationIgnoreCaseAndProviderId(String organization, Long providerId);

    /** Teams with their memberships, for the teams that the permission query already loaded. */
    @EntityGraph(attributePaths = {"memberships", "memberships.user"})
    List<Team> findWithMembershipsByOrganizationIgnoreCaseAndProviderId(String organization, Long providerId);

    @EntityGraph(attributePaths = {"repoPermissions", "repoPermissions.repository"})
    Optional<Team> findWithRepoPermissionsById(Long id);

    @EntityGraph(attributePaths = {"memberships", "memberships.user"})
    Optional<Team> findWithMembershipsById(Long id);
}
