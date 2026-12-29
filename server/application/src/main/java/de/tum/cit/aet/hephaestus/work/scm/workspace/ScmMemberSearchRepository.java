package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.support.PageableUtils;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
class ScmMemberSearchRepository implements MembershipSearch {
    private static final String MEMBERS = """
        FROM member_view m JOIN account_view a ON a.account_id=m.account_id
        LEFT JOIN standing_link_view i ON i.account_id=m.account_id AND i.provider_team_id='' AND i.provider_id=:providerId
        LEFT JOIN "user" u ON u.provider_id=i.provider_id AND u.type='USER' AND CAST(u.native_id AS text)=i.provider_user_key
        WHERE m.workspace_id=:workspaceId AND m.has_joined
          AND (NOT :hiddenOnly OR m.hidden)
          AND (NOT :notSignedIn OR (m.is_current AND a.status='UNCLAIMED'))
          AND (:accountId IS NULL OR m.account_id=:accountId)
          AND (NOT :restricted OR m.account_id IN (:matchingIds))
          AND (NOT :formerOnly OR NOT m.is_current)
          AND (NOT :activeOnly OR (m.is_current AND a.status='ACTIVE'))
          AND (NOT :visibleCurrentOnly OR (m.is_current AND NOT m.hidden AND a.status='ACTIVE'))
          AND (:query IS NULL OR (a.status NOT IN ('DELETING','DELETED')
            AND (strpos(lower(a.display_name),lower(:query))>0 OR strpos(lower(u.login),lower(:query))>0
                OR strpos(lower(u.name),lower(:query))>0)))
          AND (:teamId IS NULL OR ((:includeHiddenTeamMembers OR NOT m.hidden) AND EXISTS (SELECT 1 FROM team_membership tm JOIN team t ON t.id=tm.team_id
            WHERE tm.user_id=u.id AND t.id=:teamId AND t.organization_id=:organizationId)))
          AND (NOT :withoutTeam OR NOT EXISTS (SELECT 1 FROM team_membership tm JOIN team t ON t.id=tm.team_id
            WHERE tm.user_id=u.id AND t.organization_id=:organizationId AND t.id NOT IN (:excludedTeams)))
        """;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Page<Long> findMembers(Filter filter, List<Order> order, Pageable page) {
        var ids = query("SELECT m.account_id " + MEMBERS + orderBy(order), filter)
                .setFirstResult(PageableUtils.getOffsetAsInteger(page))
                .setMaxResults(page.getPageSize())
                .getResultList();
        return PageableExecutionUtils.getPage(
                ids, page, () -> query("SELECT count(*) " + MEMBERS, filter).getSingleResult());
    }

    private NativeQuery<Long> query(String sql, Filter filter) {
        return Objects.requireNonNull(entityManager)
                .unwrap(Session.class)
                .createNativeQuery(sql, Long.class)
                .setParameter("workspaceId", filter.workspaceId())
                .setParameter("providerId", filter.providerId(), Long.class)
                .setParameter("query", filter.query(), String.class)
                .setParameter("teamId", filter.teamId(), Long.class)
                .setParameter("organizationId", filter.organizationId(), Long.class)
                .setParameter("activeOnly", filter.activeOnly())
                .setParameter("notSignedIn", filter.notSignedIn())
                .setParameter("accountId", filter.accountId(), Long.class)
                .setParameter("restricted", filter.matchingIds() != null)
                .setParameterList("matchingIds", filter.matchingIds() == null ? List.of(-1L) : filter.matchingIds())
                .setParameter("hiddenOnly", filter.hiddenOnly())
                .setParameter("formerOnly", filter.formerOnly())
                .setParameter("visibleCurrentOnly", filter.visibleCurrentOnly())
                .setParameter("withoutTeam", filter.withoutTeam())
                .setParameterList("excludedTeams", filter.excludedTeams())
                .setParameter("includeHiddenTeamMembers", filter.includeHiddenTeamMembers());
    }

    private static String orderBy(List<Order> orders) {
        var order = new StringJoiner(", ", " ORDER BY ", "");
        for (var key : orders) {
            // Erasure also hides the provider's name and login. Sort by exactly what the member list shows.
            var expression = switch (key.field()) {
                case NAME -> """
                    lower(CASE WHEN a.status IN ('DELETING','DELETED') THEN 'Unnamed account'
                          ELSE coalesce(nullif(trim(a.display_name),''),nullif(trim(u.name),''),
                              nullif(trim(u.login),''),'Unnamed account') END)
                    """;
                case USERNAME -> "CASE WHEN a.status IN ('DELETING','DELETED') THEN NULL ELSE u.login END";
                case JOINED -> "m.joined_at";
            };
            order.add(expression + " " + key.direction().name());
        }
        return order.add("m.account_id").toString();
    }
}
