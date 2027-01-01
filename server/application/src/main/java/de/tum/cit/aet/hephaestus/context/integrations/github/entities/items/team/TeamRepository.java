package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Teams are shared mirror rows with no {@code workspace_id} (ADR 0077). A login is never a key: a provider can give it to
 * another organization. The tenancy check accepts a query with an id, with {@code server_id} or with a bound
 * workspace. The marker on the type opens no bypass, so any other query needs its own (ADR 0206).
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
@Transactional(readOnly = true)
public interface TeamRepository extends JpaRepository<Team, Long> {
    Optional<Team> findByNativeIdAndServerId(Long nativeId, Long serverId);

    /**
     * Hold the slug that GitHub checked for this team until the grant commits.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<Team> findByNativeIdAndServerIdAndSlugIgnoreCase(long nativeId, long serverId, String slug);

    /** The writer reads the row back in its own transaction before it fills in the provider's team details. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO github.team (native_id, server_id, organization_id)
        VALUES (:nativeId, :serverId, :organizationId)
        ON CONFLICT (server_id, native_id) DO NOTHING
        """, nativeQuery = true)
    void insertIfAbsent(
            @Param("nativeId") long nativeId,
            @Param("serverId") long serverId,
            @Param("organizationId") long organizationId);

    List<Team> findAllByNativeIdInAndServerId(Collection<Long> nativeIds, Long serverId);

    /**
     * Every team of one organization, as entities, so that a delete reaches {@code team_membership} through
     * {@code Team}'s {@code CascadeType.REMOVE}.
     */
    List<Team> findAllByOrganizationIdAndServerId(long organizationId, long serverId);

    /** Lock only the current holder of the exact key constrained by uk_team_organization_slug. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Team> findByOrganizationIdAndSlugAndServerId(long organizationId, String slug, long serverId);

    /**
     * Names and slugs can be reused. Only the provider and native ID identify the row whose memberships and
     * repository permissions belong to this team. The caller has proof by ID that the team belongs to
     * {@code organization}, and holds the write transaction through the field updates.
     */
    default Team findOrCreateForWrite(long nativeId, Organization organization, @Nullable String slug) {
        long serverId = Objects.requireNonNull(organization.getServerId());
        long organizationId = Objects.requireNonNull(organization.getId());
        Team team = findByNativeIdAndServerId(nativeId, serverId).orElseGet(() -> {
            insertIfAbsent(nativeId, serverId, organizationId);
            return findByNativeIdAndServerId(nativeId, serverId).orElseThrow();
        });

        String present = slug == null ? team.getSlug() : slug;
        if (present != null && !(team.belongsTo(organizationId) && present.equals(team.getSlug()))) {
            // Release the slug before the team takes it. A unique constraint failure aborts the transaction.
            findByOrganizationIdAndSlugAndServerId(organizationId, present, serverId)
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
            SELECT t.id FROM github.team t WHERE t.organization_id = ANY(CAST(:organizationIds AS bigint[]))
            UNION
            SELECT c.id FROM github.team c JOIN below b ON c.parent_id = b.id WHERE c.organization_id IS NULL
        ), held AS (
            SELECT r.id FROM github.repository r WHERE r.organization_id = ANY(CAST(:organizationIds AS bigint[]))
              OR r.id = ANY(CAST(:repositoryIds AS bigint[]))
        )
        SELECT t.id FROM github.team t WHERE t.organization_id IS NULL AND t.server_id = :serverId AND (
            t.id IN (SELECT id FROM below)
            OR EXISTS (SELECT 1 FROM github.team_repository p JOIN held h ON h.id = p.repository_id
                       WHERE p.team_id = t.id)
            OR EXISTS (SELECT 1 FROM github.requested_team q JOIN github.pull_request i ON i.id = q.pull_request_id
                       JOIN held h ON h.id = i.repository_id WHERE q.team_id = t.id))
        """, nativeQuery = true)
    List<Long> findIdsWithoutOrganizationLinkedTo(long serverId, Long[] organizationIds, Long[] repositoryIds);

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
        SELECT workspace_id FROM github.workspace_team WHERE team_id = :teamId
        """, nativeQuery = true)
    List<Long> findWorkspaceIdsWithSettings(@Param("teamId") long teamId);

    /** Removes everything that the workspace set for a team. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM github.workspace_team WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteSettings(long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM github.workspace_team s USING github.team t
        WHERE s.workspace_id = :workspaceId AND t.id = s.team_id AND t.organization_id = :organizationId
        """, nativeQuery = true)
    void deleteOrganizationSettings(long workspaceId, long organizationId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM github.workspace_team s USING github.team t
        WHERE s.workspace_id = :workspaceId AND t.id = s.team_id AND t.organization_id IS NULL
          AND t.id = ANY(CAST(:teamIds AS bigint[]))
        """, nativeQuery = true)
    void deleteSettingsOfTeamsWithoutOrganization(long workspaceId, Long[] teamIds);

    /** Teams with their memberships, for the teams that the permission query already loaded. */
    @EntityGraph(attributePaths = {"memberships", "memberships.user"})
    List<Team> findWithMembershipsByOrganizationIdAndServerId(long organizationId, long serverId);

    @EntityGraph(attributePaths = {"memberships", "memberships.user"})
    Optional<Team> findWithMembershipsById(Long id);
}
