package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("SCM activity actors are selected through explicit account membership and exact identity")
@Transactional(readOnly = true)
public interface ScmMemberRepository extends Repository<ProviderUser, Long> {
    // A contributor can be hidden without ever having been a current member.
    @Query(value = """
        SELECT DISTINCT u.id FROM member_view m
        JOIN person_view p ON p.account_id = m.account_id AND p.provider_team_id = ''
        JOIN provider_user u ON u.server_id = p.server_id AND u.provider_user_key = p.provider_user_key
            AND u.provider_team_id = p.provider_team_id
        WHERE m.workspace_id = :workspaceId AND m.hidden
        """, nativeQuery = true)
    Set<Long> findHiddenUserIdsByWorkspaceId(@Param("workspaceId") long workspaceId);
}
