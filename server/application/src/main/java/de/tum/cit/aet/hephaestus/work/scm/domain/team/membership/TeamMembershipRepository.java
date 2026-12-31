package de.tum.cit.aet.hephaestus.work.scm.domain.team.membership;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Repository for team membership records.
 *
 * <p>Memberships are shared mirror rows with no {@code workspace_id} (ADR 0077). They are reached through their team.
 */
@Repository
public interface TeamMembershipRepository extends JpaRepository<TeamMembership, TeamMembership.Id> {
    /**
     * Delete a membership by team and user IDs.
     *
     * @param teamId the team ID
     * @param userId the user ID
     */
    void deleteByTeam_IdAndUser_Id(Long teamId, Long userId);

    /**
     * Check if a membership exists by team and user IDs.
     *
     * @param teamId the team ID
     * @param userId the user ID
     * @return true if the membership exists
     */
    boolean existsByTeam_IdAndUser_Id(Long teamId, Long userId);

    /** The membership of one person in one team. */
    @WorkspaceAgnostic("Team memberships are shared mirror rows reached through their team (ADR 0077)")
    Optional<TeamMembership> findByTeam_IdAndUser_Id(Long teamId, Long userId);

    /** Every member of a team: those the team lists itself and those it inherits from a parent group. */
    @Query("""
            SELECT u.id FROM User u
            WHERE EXISTS (SELECT 1 FROM TeamMembership m WHERE m.user = u AND m.team.id = :teamId)
               OR EXISTS (SELECT 1 FROM TeamInheritedMember h WHERE h.user = u AND h.team.id = :teamId)
        """)
    @WorkspaceAgnostic("Team memberships are shared mirror rows reached through their team (ADR 0077)")
    Set<Long> findMembersWithInherited(@Param("teamId") long teamId);

    /**
     * Collect distinct user IDs of every member of a team of the given organization.
     * <p>
     * Used to reconcile workspace memberships from the team graph — e.g., tutors
     * who are subgroup maintainers and therefore appear in {@code team_membership}
     * but not in {@code organization_membership}, and students who are members only of a project, whom the team
     * of the project's group lists.
     *
     * @return distinct user IDs of all members of teams of that organization
     */
    @Query("""
            SELECT DISTINCT tm.user.id
            FROM TeamMembership tm
            WHERE tm.team.organization.id = :organizationId
        """)
    @WorkspaceAgnostic(
            "Reconciles a workspace's members from the shared teams of the organization that the workspace is bound to")
    Set<Long> findDistinctUserIdsOfTeams(@Param("organizationId") long organizationId);
}
