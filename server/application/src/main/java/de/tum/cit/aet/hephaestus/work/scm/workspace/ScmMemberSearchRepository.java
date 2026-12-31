package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import lombok.RequiredArgsConstructor;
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
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ScmMemberSearchRepository implements MembershipSearch {
    private static final String MEMBERS = """
        FROM member_view m JOIN account_view a ON a.account_id=m.account_id
        LEFT JOIN standing_link_view i ON i.account_id=m.account_id AND i.provider_team_id='' AND i.provider_id=:providerId
        LEFT JOIN "user" u ON u.provider_id=i.provider_id AND u.type='USER' AND CAST(u.native_id AS text)=i.provider_user_key
        WHERE m.workspace_id=:workspaceId AND m.has_joined
          AND (NOT :activeOnly OR (m.is_current AND a.status='ACTIVE'))
          AND (:query IS NULL OR (a.status NOT IN ('DELETING','DELETED')
            AND (strpos(lower(a.display_name),lower(:query))>0 OR strpos(lower(u.login),lower(:query))>0
                OR strpos(lower(u.name),lower(:query))>0)))
          AND (CAST(:teamMembers AS bigint[]) IS NULL OR u.id = ANY(CAST(:teamMembers AS bigint[])))
        """;

    private final WorkspaceMirror mirror;
    private final ConnectedProvider providers;
    private final TeamMembershipRepository teamMemberships;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Page<Long> findMembers(Filter filter, List<Order> order, Pageable page) {
        var teamId = filter.teamId();
        Long providerId = teamId == null
                ? providers.findIdentityProviderId(filter.workspaceId()).orElse(null)
                : mirror.team(filter.workspaceId(), teamId)
                        .map(Team::getProviderId)
                        .orElse(null);
        if (teamId != null && providerId == null) return Page.empty(page);
        Long[] teamMembers = teamId == null
                ? null
                : teamMemberships.findMembersWithInherited(teamId).toArray(Long[]::new);
        var ids = query("SELECT m.account_id " + MEMBERS + orderBy(order), filter, providerId, teamMembers)
                .setFirstResult(PageableUtils.getOffsetAsInteger(page))
                .setMaxResults(page.getPageSize())
                .getResultList();
        return PageableExecutionUtils.getPage(
                ids,
                page,
                () -> query("SELECT count(*) " + MEMBERS, filter, providerId, teamMembers)
                        .getSingleResult());
    }

    private NativeQuery<Long> query(
            String sql, Filter filter, @Nullable Long providerId, Long @Nullable [] teamMembers) {
        return Objects.requireNonNull(entityManager)
                .unwrap(Session.class)
                .createNativeQuery(sql, Long.class)
                .setParameter("workspaceId", filter.workspaceId())
                .setParameter("providerId", providerId, Long.class)
                .setParameter("query", filter.query(), String.class)
                .setParameter("teamMembers", teamMembers, Long[].class)
                .setParameter("activeOnly", filter.activeOnly());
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
