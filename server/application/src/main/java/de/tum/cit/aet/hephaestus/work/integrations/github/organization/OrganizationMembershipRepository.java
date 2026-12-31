package de.tum.cit.aet.hephaestus.work.integrations.github.organization;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Organization memberships are shared mirror rows with no {@code workspace_id} (ADR 0077). Each read is keyed by
 * the id of an organization that the caller resolved through its workspace or the sync.
 */
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface OrganizationMembershipRepository
        extends JpaRepository<OrganizationMembership, OrganizationMembershipId> {
    record Member(
            Long id,
            Long nativeId,
            String login,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String htmlUrl,
            @Nullable String nativeRole,
            @Nullable String origin) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.integrations.github.organization.OrganizationMembershipRepository$Member(
            u.id, u.nativeId, u.login, u.name, u.avatarUrl, u.htmlUrl, m.nativeRole, m.membershipOrigin)
        FROM OrganizationMembership m JOIN User u ON u.id = m.userId
        WHERE m.organizationId = :orgId AND u.providerId = :providerId AND u.type = 'USER'
        ORDER BY u.login, u.id
        """)
    List<Member> roster(long orgId, long providerId);

    @Query("SELECT m.userId FROM OrganizationMembership m WHERE m.organizationId = :orgId")
    List<Long> findUserIdsByOrganizationId(@Param("orgId") Long organizationId);

    List<OrganizationMembership> findByOrganizationId(Long organizationId);

    Optional<OrganizationMembership> findByOrganizationIdAndUserId(Long organizationId, Long userId);

    default int upsertMembership(Long organizationId, Long userId, OrganizationMemberRole role) {
        return upsertMembership(organizationId, userId, role, null, null);
    }

    default int upsertMembership(
            Long organizationId,
            Long userId,
            OrganizationMemberRole role,
            @Nullable String nativeRole,
            @Nullable String origin) {
        return upsertMembership(organizationId, userId, role, new Grant(nativeRole, origin, null, null));
    }

    /** How the tool gives the membership: its own role name, where it comes from, the group that gives it, its end. */
    record Grant(
            @Nullable String nativeRole,
            @Nullable String origin,
            @Nullable Long groupId,
            @Nullable Instant expiresAt) {}

    /**
     * Stores the membership and returns the row count: 0 when the database refused the row because an erasure
     * restricts the person (#6185).
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO organization_membership (organization_id, user_id, role, native_role, membership_origin,
            granted_by_group_id, expires_at)
        VALUES (:orgId, :userId, :#{#role.name()}, CAST(:#{#grant.nativeRole()} AS varchar),
            CAST(:#{#grant.origin()} AS varchar), CAST(:#{#grant.groupId()} AS bigint),
            CAST(:#{#grant.expiresAt()} AS timestamptz))
        ON CONFLICT (organization_id, user_id)
        DO UPDATE SET role = EXCLUDED.role, native_role = EXCLUDED.native_role,
            membership_origin = EXCLUDED.membership_origin, granted_by_group_id = EXCLUDED.granted_by_group_id,
            expires_at = EXCLUDED.expires_at
        """, nativeQuery = true)
    int upsertMembership(
            @Param("orgId") Long organizationId,
            @Param("userId") Long userId,
            @Param("role") OrganizationMemberRole role,
            @Param("grant") Grant grant);

    /**
     * Stores the membership of a person whose role the provider does not name: a stored role stays, and a new membership
     * gets {@code MEMBER}. Returns the row count like the role upsert.
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO organization_membership (organization_id, user_id, role)
        VALUES (:orgId, :userId, 'MEMBER')
        ON CONFLICT (organization_id, user_id)
        DO UPDATE SET role = organization_membership.role
        """, nativeQuery = true)
    int upsertMembershipWithoutRole(@Param("orgId") Long organizationId, @Param("userId") Long userId);

    /**
     * Drop the whole membership mirror for one organization — the org-tier half of
     * {@code workspace.ScmWorkspaceContentEraser}, run only after the eraser has established that no
     * non-purged workspace is still bound to this organization. The organization row itself
     * is global and survives; only the person↔org edges this instance mirrored are removed.
     * Idempotent.
     */
    @WorkspaceAgnostic(
            "Erasing the last workspace bound to a shared organization drops that organization's membership mirror")
    @Modifying
    @Transactional
    @Query("DELETE FROM OrganizationMembership m WHERE m.organizationId = :orgId")
    void deleteByOrganizationId(@Param("orgId") Long organizationId);

    @WorkspaceAgnostic(
            "Membership sync and webhooks remove the members that the provider no longer lists from one shared"
                    + " organization")
    @Modifying
    @Transactional
    @Query("DELETE FROM OrganizationMembership m WHERE m.organizationId = :orgId AND m.userId IN :userIds")
    void deleteByOrganizationIdAndUserIdIn(
            @Param("orgId") Long organizationId, @Param("userIds") Collection<Long> userIds);
}
