package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ToolPlaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipSearch;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
        LEFT JOIN standing_link_view i ON i.account_id=m.account_id AND i.provider_team_id='' AND i.server_id=:serverId
        LEFT JOIN provider_user u ON u.server_id=i.server_id AND u.type='USER' AND u.provider_user_key=i.provider_user_key
          AND u.provider_team_id=i.provider_team_id
        WHERE m.workspace_id=:workspaceId AND m.has_joined
          AND (NOT :activeOnly OR (m.is_current AND a.status='ACTIVE'))
          AND (:query IS NULL OR (a.status NOT IN ('DELETING','DELETED')
            AND (strpos(lower(a.display_name),lower(:query))>0 OR strpos(lower(u.login),lower(:query))>0
                OR strpos(lower(u.name),lower(:query))>0)))
          AND (CAST(:teamMembers AS bigint[]) IS NULL OR u.id = ANY(CAST(:teamMembers AS bigint[])))
        """;

    private final ConnectedProvider providers;
    private final List<ToolPlaces> tools;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Page<Long> findMembers(Filter filter, List<Order> order, Pageable page) {
        Long serverId;
        Long[] teamMembers = null;
        if (filter.teamId() == null) {
            serverId = providers.findIdentityServerId(filter.workspaceId()).orElse(null);
        } else {
            var team =
                    team(filter.workspaceId(), Long.toString(filter.teamId())).orElse(null);
            if (team == null) return Page.empty(page);
            serverId = team.serverId();
            teamMembers = tools.stream()
                    .flatMap(tool -> tool.members(filter.workspaceId(), Set.of(team.key())).stream())
                    .map(member -> member.account().getUserId())
                    .toArray(Long[]::new);
        }
        var named = teamMembers;
        var ids = query("SELECT m.account_id " + MEMBERS + orderBy(order), filter, serverId, named)
                .setFirstResult(PageableUtils.getOffsetAsInteger(page))
                .setMaxResults(page.getPageSize())
                .getResultList();
        return PageableExecutionUtils.getPage(
                ids,
                page,
                () -> query("SELECT count(*) " + MEMBERS, filter, serverId, named)
                        .getSingleResult());
    }

    /** Empty for a team that its tool keeps secret from the reader, like for an unknown one. */
    private Optional<ToolPlaces.Group> team(long workspaceId, String number) {
        var reader = CurrentAccount.idOrNull();
        if (reader == null) return Optional.empty();
        return tools.stream()
                .flatMap(tool -> tool.groups(workspaceId, reader, true).stream())
                .filter(group -> group.named("team", number))
                .findFirst();
    }

    private NativeQuery<Long> query(String sql, Filter filter, @Nullable Long serverId, Long @Nullable [] teamMembers) {
        return Objects.requireNonNull(entityManager)
                .unwrap(Session.class)
                .createNativeQuery(sql, Long.class)
                .setParameter("workspaceId", filter.workspaceId())
                .setParameter("serverId", serverId, Long.class)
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
