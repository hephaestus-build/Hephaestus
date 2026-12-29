package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("Every read joins the requested workspace's known memberships")
interface WorkspacePeopleQueryRepository extends Repository<User, Long> {

    String MEMBERS = """
        FROM member_view m JOIN standing_link_view i ON i.account_id = m.account_id AND i.provider_team_id = ''
        JOIN "user" u ON u.provider_id = i.provider_id AND CAST(u.native_id AS text) = i.provider_user_key
        WHERE m.workspace_id = :workspaceId AND m.has_joined AND u.type = 'USER' AND u.provider_id = :providerId
        """;

    interface Actor {
        long getAccountId();

        long getUserId();

        boolean getAutomation();

        String getLogin();

        @Nullable
        String getName();

        @Nullable
        String getAvatarUrl();

        @Nullable
        String getProfileUrl();
    }

    @Query(value = """
        SELECT m.account_id AS accountId, u.id AS userId, u.login, u.name, u.avatar_url AS avatarUrl,
            u.html_url AS profileUrl,
            EXISTS (SELECT 1 FROM activity_automation a WHERE a.workspace_id = m.workspace_id AND a.user_id = u.id)
                AS automation
        """ + MEMBERS + " AND m.account_id IN (:accountIds) ORDER BY u.id", nativeQuery = true)
    List<Actor> actors(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") long providerId,
            @Param("accountIds") Collection<Long> accountIds);

    @Query(value = "SELECT m.account_id " + MEMBERS + " AND u.id = :userId", nativeQuery = true)
    Optional<Long> accountForActor(
            @Param("workspaceId") long workspaceId, @Param("providerId") long providerId, @Param("userId") long userId);

    interface TeamName {
        long getUserId();

        long getId();

        String getName();
    }

    @Query(value = """
        SELECT tm.user_id AS userId, t.id, t.name
        FROM team_membership tm JOIN team t ON t.id = tm.team_id
        WHERE t.organization_id = :organizationId AND t.id NOT IN (:excluded)
          AND tm.user_id IN (:actorIds)
        ORDER BY lower(t.name), t.id
        """, nativeQuery = true)
    List<TeamName> teams(
            @Param("organizationId") long organizationId,
            @Param("actorIds") Collection<Long> actorIds,
            @Param("excluded") Collection<Long> excluded);
}
