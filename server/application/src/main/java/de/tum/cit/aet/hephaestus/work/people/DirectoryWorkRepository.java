package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredRepositoryScope;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface DirectoryWorkRepository extends Repository<Issue, Long> {

    record OpenItem(
            long accountId,
            long actorId,
            long providerId,
            long connectionId,
            long repositoryId,
            String path,
            long itemId,
            boolean pullRequest,
            int number,
            String title,
            @Nullable String url,
            boolean draft,
            @Nullable String decision,
            @Nullable String checks) {}

    @Query(value = """
            SELECT m.account_id, u.id AS actor_id, w.provider_id, rtm.connection_id, r.id AS repository_id, r.name_with_owner AS path,
                w.id AS item_id, w.issue_type = 'PULL_REQUEST' AS pull_request, w.number, w.title, w.html_url AS url,
                coalesce(w.is_draft, false) AS draft, w.review_decision AS decision,
                CASE WHEN w.head_check_sha = w.head_ref_oid THEN w.head_check_state END AS checks
            FROM issue w
            JOIN repository r ON r.id = w.repository_id AND w.provider_id = r.provider_id
            JOIN repository_to_monitor rtm ON rtm.workspace_id = :workspaceId
                AND rtm.name_with_owner = r.name_with_owner AND
        """ + MonitoredRepositoryScope.NATIVE_RTM_R + """
            JOIN LATERAL (
                SELECT w.author_id AS user_id WHERE w.issue_type = 'PULL_REQUEST'
                UNION ALL
                SELECT a.user_id FROM issue_assignee a WHERE w.issue_type = 'ISSUE' AND a.issue_id = w.id
            ) actor ON true
            JOIN "user" u ON u.id = actor.user_id AND u.provider_id = w.provider_id AND u.type = 'USER'
            JOIN standing_link_view i ON i.provider_id = u.provider_id AND i.provider_team_id = ''
                AND i.provider_user_key = CAST(u.native_id AS text)
            JOIN member_view m ON m.account_id = i.account_id AND m.workspace_id = :workspaceId
            WHERE w.state = 'OPEN' AND w.deleted_at IS NULL AND r.id IN (:repositories)
                AND m.is_current AND NOT m.hidden
            ORDER BY w.updated_at DESC NULLS LAST, w.id DESC
        """, nativeQuery = true)
    List<OpenItem> openItems(@Param("workspaceId") long workspaceId, @Param("repositories") Set<Long> repositories);
}
