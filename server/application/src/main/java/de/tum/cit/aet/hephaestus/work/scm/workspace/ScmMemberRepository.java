package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("SCM activity actors are selected through explicit account membership and exact identity")
public interface ScmMemberRepository extends Repository<User, Long> {
    // A contributor can be hidden without ever having been a current member.
    @Query(value = """
        SELECT DISTINCT u.id FROM member_view m
        JOIN person_view p ON p.account_id = m.account_id AND p.provider_team_id = ''
        JOIN "user" u ON u.provider_id = p.provider_id AND CAST(u.native_id AS text) = p.provider_user_key
        WHERE m.workspace_id = :workspaceId AND m.hidden
        """, nativeQuery = true)
    Set<Long> findHiddenUserIdsByWorkspaceId(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic(
            "The caller resolves the ids in one workspace. Their teams belong to the shared provider mirror.")
    @Query("""
        SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.teamMemberships tm LEFT JOIN FETCH tm.team t
        LEFT JOIN FETCH t.organization WHERE u.id IN :ids
        """)
    List<User> withTeams(@Param("ids") List<Long> ids);
}
