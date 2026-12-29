package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("SCM activity actors are selected through explicit account membership and exact identity")
public interface ScmMemberRepository extends Repository<User, Long> {
    String CURRENT = """
        FROM "user" u JOIN standing_link_view i ON i.provider_id=u.provider_id AND i.provider_team_id=''
            AND i.provider_user_key=CAST(u.native_id AS text)
        JOIN member_view m ON m.account_id=i.account_id
        WHERE m.workspace_id=:workspaceId AND m.is_current
        """;

    interface Member {
        long getUserId();

        boolean getHidden();
    }

    @Query(value = "SELECT u.id AS userId, bool_or(m.hidden) AS hidden " + CURRENT + """
            AND u.type='USER' AND (CAST(:providerId AS bigint) IS NULL OR u.provider_id=:providerId)
            AND (CAST(:login AS text) IS NULL OR lower(u.login)=lower(CAST(:login AS text)))
            GROUP BY u.id
            """, nativeQuery = true)
    List<Member> currentMembers(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") @Nullable Long providerId,
            @Param("login") @Nullable String login);

    @Query(value = "SELECT DISTINCT u.id " + CURRENT + " AND m.hidden", nativeQuery = true)
    Set<Long> findHiddenUserIdsByWorkspaceId(@Param("workspaceId") long workspaceId);

    interface VisibleActor {
        String getName();

        long getUserId();

        long getAccountId();
    }

    @Query(
            value =
                    "SELECT DISTINCT u.id AS userId, m.account_id AS accountId, coalesce(nullif(u.name,''),u.login) AS name "
                            + CURRENT + """
            AND NOT m.hidden AND u.type='USER'
            AND EXISTS (SELECT 1 FROM account_view a WHERE a.account_id=m.account_id AND a.status='ACTIVE')
            """,
            nativeQuery = true)
    List<VisibleActor> visibleActors(@Param("workspaceId") long workspaceId);

    default Set<Long> visibleMemberIds(long workspaceId) {
        return visibleActors(workspaceId).stream().map(VisibleActor::getUserId).collect(Collectors.toSet());
    }

    @WorkspaceAgnostic(
            "The ids come from current members in one workspace. Their teams belong to the shared provider mirror.")
    @Query("""
        SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.teamMemberships tm LEFT JOIN FETCH tm.team t
        LEFT JOIN FETCH t.organization WHERE u.id IN :ids
        """)
    List<User> withTeams(@Param("ids") List<Long> ids);

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    default Optional<User> findMemberByLogin(long workspaceId, String login, long providerId) {
        var member = DataAccessUtils.optionalResult(currentMembers(workspaceId, providerId, login));
        return member.flatMap(row -> DataAccessUtils.optionalResult(withTeams(List.of(row.getUserId()))));
    }
}
