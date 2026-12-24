package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("SCM activity actors are selected through explicit account membership and exact identity")
public interface ScmMemberRepository extends Repository<User, Long>, MembershipSearch {
    /**
     * A member whose erasure runs or failed is listed without a name, so no search matches them by one. The status is
     * the whole suppression set for accounts here: admission moves the account to DELETING with its restrictions.
     */
    @Override
    @Query("""
        SELECT m FROM Membership m JOIN Account a ON a.id=m.id.accountId
        LEFT JOIN User u ON u.providerId=:providerId AND u.type='USER' AND EXISTS (
          SELECT i.id FROM Identity i WHERE i.account.id=m.id.accountId AND i.disabledAt IS NULL
            AND i.providerTeamId='' AND i.providerId=u.providerId AND i.providerUserKey=CAST(u.nativeId AS string))
        WHERE m.workspace.id=:workspaceId AND m.neverJoined = false
          AND (:activeOnly = false OR (m.leftAt IS NULL
            AND a.status = de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.ACTIVE))
          AND (CAST(:query AS string) IS NULL OR (a.status NOT IN (
              de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETING,
              de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETED)
            AND (LOCATE(LOWER(CAST(:query AS string)),LOWER(a.displayName))>0
              OR LOCATE(LOWER(CAST(:query AS string)),LOWER(u.login))>0
              OR LOCATE(LOWER(CAST(:query AS string)),LOWER(u.name))>0)))
          AND (:teamId IS NULL OR EXISTS (SELECT tm.id FROM TeamMembership tm
            WHERE tm.user.id=u.id AND tm.team.id=:teamId AND tm.team.providerId=:providerId
              AND EXISTS (SELECT o.id FROM Organization o WHERE o.id=m.workspace.organizationId
                AND o.providerId=tm.team.providerId AND LOWER(o.login)=LOWER(tm.team.organization))))
        """)
    Page<Membership> findMembers(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") @Nullable Long providerId,
            @Param("query") @Nullable String query,
            @Param("teamId") @Nullable Long teamId,
            @Param("activeOnly") boolean activeOnly,
            Pageable pageable);

    @Query("""
        SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.teamMemberships tm LEFT JOIN FETCH tm.team
        WHERE u.type = 'USER' AND EXISTS (
            SELECT m.id.accountId FROM Membership m, Identity i WHERE m.workspace.id = :workspaceId
            AND m.leftAt IS NULL AND i.account.id = m.id.accountId AND i.disabledAt IS NULL
            AND i.providerTeamId = '' AND i.providerId = u.providerId
            AND i.providerUserKey = CAST(u.nativeId AS string))
        """)
    List<User> findHumanUsersWithTeamsByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Query("""
        SELECT u.id FROM User u WHERE EXISTS (
            SELECT m.id.accountId FROM Membership m, Identity i WHERE m.workspace.id = :workspaceId
            AND m.hidden = true AND m.leftAt IS NULL AND i.account.id = m.id.accountId
            AND i.disabledAt IS NULL AND i.providerTeamId = '' AND i.providerId = u.providerId
            AND i.providerUserKey = CAST(u.nativeId AS string))
        """)
    Set<Long> findHiddenUserIdsByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Query("""
        SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.teamMemberships tm LEFT JOIN FETCH tm.team
        WHERE u.type = 'USER' AND u.providerId = :providerId AND LOWER(u.login) = LOWER(:login)
          AND EXISTS (
            SELECT m.id.accountId FROM Membership m, Identity i WHERE m.workspace.id = :workspaceId
            AND m.leftAt IS NULL AND i.account.id = m.id.accountId AND i.disabledAt IS NULL
            AND i.providerTeamId = '' AND i.providerId = u.providerId
            AND i.providerUserKey = CAST(u.nativeId AS string))
        """)
    Optional<User> findMemberByLogin(
            @Param("workspaceId") long workspaceId, @Param("login") String login, @Param("providerId") long providerId);
}
