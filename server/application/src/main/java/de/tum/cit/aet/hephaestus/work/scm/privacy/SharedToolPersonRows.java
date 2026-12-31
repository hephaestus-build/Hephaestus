package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ToolPersonRows;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

/** The tools that still store their work in the shared tables. The last tool with its own tables removes this class. */
@Component
@ConditionalOnServerRole
class SharedToolPersonRows implements ToolPersonRows {
    private static final Set<String> STORES = Set.of(
            "organization_membership",
            "team_membership",
            "team_inherited_member",
            "repository_collaborator",
            // Links to an item (#6188).
            "issue_assignee",
            "pull_request_requested_reviewers",
            "issue_merger",
            "issue_closer",
            "requested_reviewer_requester",
            "requested_team_requester",
            "pull_request_review_thread",
            // Authors of its texts (#6208).
            "issue",
            "milestone",
            "issue_comment",
            "pull_request_review",
            "pull_request_review_comment");

    private final JdbcTemplate jdbc;
    private final List<PersonDataContributor> stores;

    SharedToolPersonRows(JdbcTemplate jdbc, ScmPersonDataCatalog catalog) {
        this.jdbc = jdbc;
        this.stores = catalog.contributors().stream()
                .filter(store -> STORES.contains(store.store()))
                .toList();
        if (stores.size() != STORES.size())
            throw new IllegalStateException("The catalog lacks a store that a write can restore");
    }

    @Override
    public List<PersonDataContributor> stores() {
        return stores;
    }

    @Override
    public Set<Long> named(Collection<Long> userIds) {
        return Set.copyOf(jdbc.query("""
                SELECT u.id FROM unnest(CAST(? AS bigint[])) AS u(id)
                WHERE EXISTS (SELECT 1 FROM organization_membership m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM team_inherited_member m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM team_membership m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM repository_collaborator m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue_assignee m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_requested_reviewers m WHERE m.user_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue m WHERE m.merged_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue m WHERE m.closed_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_requested_reviewers m WHERE m.requested_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_requested_team m WHERE m.requested_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_review_thread m WHERE m.resolved_by_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM milestone m WHERE m.creator_id = u.id)
                    OR EXISTS (SELECT 1 FROM issue_comment m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_review m WHERE m.author_id = u.id)
                    OR EXISTS (SELECT 1 FROM pull_request_review_comment m WHERE m.author_id = u.id)
                """, (rs, row) -> rs.getLong(1), new SqlArrayValue("bigint", userIds.toArray())));
    }
}
