package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ScmMemberSearch implements MembershipSearch {
    private static final String MEMBERS = """
        FROM member_view m JOIN account_view a ON a.account_id=m.account_id
        LEFT JOIN "user" u ON u.provider_id=:providerId AND u.type='USER' AND EXISTS (
            SELECT 1 FROM standing_link_view i WHERE i.account_id=m.account_id
            AND i.provider_team_id='' AND i.provider_id=u.provider_id AND i.provider_user_key=CAST(u.native_id AS text))
        WHERE m.workspace_id=:workspaceId AND m.has_joined
          AND (NOT :activeOnly OR (m.is_current AND a.status='ACTIVE'))
          AND (:query IS NULL OR (a.status NOT IN ('DELETING','DELETED')
            AND (strpos(lower(a.display_name),lower(:query))>0 OR strpos(lower(u.login),lower(:query))>0
                OR strpos(lower(u.name),lower(:query))>0)))
          AND (:teamId IS NULL OR EXISTS (SELECT 1 FROM team_membership tm JOIN team t ON t.id=tm.team_id
            WHERE tm.user_id=u.id AND t.id=:teamId AND t.organization_id=:organizationId))
        """;

    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public Page<Long> findMembers(Filter filter, List<Order> order, Pageable page) {
        var parameters = new MapSqlParameterSource()
                .addValue("workspaceId", filter.workspaceId())
                .addValue("providerId", filter.providerId(), Types.BIGINT)
                .addValue("query", filter.query(), Types.VARCHAR)
                .addValue("teamId", filter.teamId(), Types.BIGINT)
                .addValue("organizationId", filter.organizationId(), Types.BIGINT)
                .addValue("activeOnly", filter.activeOnly())
                .addValue("size", page.getPageSize())
                .addValue("offset", page.getOffset());
        var ids = jdbc.query(
                "SELECT m.account_id " + MEMBERS + orderBy(order) + " LIMIT :size OFFSET :offset",
                parameters,
                (rs, row) -> rs.getLong(1));
        return PageableExecutionUtils.getPage(
                ids,
                page,
                () -> Objects.requireNonNull(
                        jdbc.queryForObject("SELECT count(*) " + MEMBERS, parameters, Long.class)));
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
