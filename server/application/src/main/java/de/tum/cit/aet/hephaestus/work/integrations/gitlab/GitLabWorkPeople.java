package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

/** Who has a role on GitLab's issues and merge requests. */
@Component
@RequiredArgsConstructor
class GitLabWorkPeople implements ToolWorkPeople {
    private static final String ON_CHANGES = "(n.new_path IS NOT NULL OR n.old_path IS NOT NULL)";

    /** GitLab has no review of its own. The first note of a discussion on the changes is one. */
    private static final String STARTING_NOTES = """
            gitlab.note n JOIN gitlab.merge_request m ON m.id=n.merge_request_id
            WHERE n.discussion_id IS NOT NULL AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
                AND NOT EXISTS (SELECT 1 FROM gitlab.note earlier WHERE earlier.discussion_id=n.discussion_id
                    AND (earlier.created_at,earlier.native_id)<(n.created_at,n.native_id))
            """;

    private static final Map<Part, String> ROLES = Map.of(
            Part.AUTHOR,
            """
            SELECT id AS item_id,author_id AS user_id FROM gitlab.issue
            UNION ALL SELECT id,author_id FROM gitlab.merge_request
            """,
            Part.COMMENT,
            """
            SELECT n.issue_id AS item_id,n.author_id AS user_id FROM gitlab.note n WHERE n.issue_id IS NOT NULL
            UNION ALL SELECT n.merge_request_id,n.author_id FROM gitlab.note n
            WHERE n.merge_request_id IS NOT NULL AND NOT
            """ + ON_CHANGES,
            Part.DIFF_COMMENT,
            "SELECT n.merge_request_id AS item_id,n.author_id AS user_id FROM gitlab.note n"
                    + " WHERE n.merge_request_id IS NOT NULL AND "
                    + ON_CHANGES,
            Part.REVIEW,
            "SELECT merge_request_id AS item_id,user_id FROM gitlab.approval"
                    + " UNION ALL SELECT n.merge_request_id,n.author_id FROM "
                    + STARTING_NOTES
                    + " AND n.author_id IS DISTINCT FROM m.author_id",
            Part.THREAD,
            """
            SELECT merge_request_id AS item_id,resolved_by_id AS user_id FROM gitlab.discussion
            WHERE merge_request_id IS NOT NULL
            """,
            Part.COMMIT_AUTHOR,
            """
            SELECT mc.merge_request_id AS item_id,c.author_id AS user_id FROM gitlab.merge_request_commit mc
            JOIN git_commit c ON c.id=mc.commit_id
            UNION ALL SELECT mc.merge_request_id,c.user_id FROM gitlab.merge_request_commit mc
            JOIN commit_contributor c ON c.commit_id=mc.commit_id WHERE c.role<>'COMMITTER'
            """,
            Part.COMMITTER,
            """
            SELECT mc.merge_request_id AS item_id,c.committer_id AS user_id FROM gitlab.merge_request_commit mc
            JOIN git_commit c ON c.id=mc.commit_id
            UNION ALL SELECT mc.merge_request_id,c.user_id FROM gitlab.merge_request_commit mc
            JOIN commit_contributor c ON c.commit_id=mc.commit_id WHERE c.role='COMMITTER'
            """,
            Part.OTHER,
            """
            SELECT id AS item_id,merge_user_id AS user_id FROM gitlab.merge_request
            UNION ALL SELECT id,closed_by_id FROM gitlab.merge_request
            UNION ALL SELECT id,closed_by_id FROM gitlab.issue
            UNION ALL SELECT issue_id,user_id FROM gitlab.issue_assignee
            UNION ALL SELECT merge_request_id,user_id FROM gitlab.merge_request_assignee
            UNION ALL SELECT merge_request_id,user_id FROM gitlab.reviewer
            UNION ALL SELECT merge_request_id,requested_by_id FROM gitlab.reviewer
            """);

    private final JdbcTemplate jdbc;

    // The condition is on the key of the union: a condition on a joined row does not reach every branch of it.
    @Override
    public List<Role> roles(Collection<Long> itemIds, Set<Part> parts) {
        if (parts.isEmpty()) return List.of();
        return jdbc.query(
                "SELECT DISTINCT roles.item_id,u.id,u.provider_id,u.native_id::text FROM (" + union(parts)
                        + ") roles JOIN \"user\" u ON u.id=roles.user_id WHERE roles.item_id=ANY(?)",
                (rs, row) -> new Role(
                        rs.getLong(1), rs.getLong(2), person(rs.getLong(3), Objects.requireNonNull(rs.getString(4)))),
                bigints(itemIds));
    }

    @Override
    public List<Long> itemsNaming(Collection<Long> userIds) {
        return ids(
                "SELECT DISTINCT item_id FROM (" + union(EnumSet.allOf(Part.class)) + ") roles WHERE user_id=ANY(?)",
                userIds);
    }

    @Override
    public List<StoredWork> stored(Collection<Long> itemIds) {
        return jdbc.query(
                """
                SELECT w.id,w.change,w.authored_text_erased,p.id,p.provider_id,p.native_id,s.type,s.server_url
                FROM (SELECT id,false AS change,authored_text_erased,project_id FROM gitlab.issue
                    UNION ALL SELECT id,true,authored_text_erased,project_id FROM gitlab.merge_request) w
                JOIN gitlab.project p ON p.id=w.project_id JOIN integration_server_view s ON s.id=p.provider_id
                WHERE w.id=ANY(?)
                """,
                (rs, row) -> new StoredWork(
                        rs.getLong(1),
                        rs.getBoolean(2),
                        rs.getBoolean(3),
                        new Place(
                                rs.getLong(4),
                                rs.getLong(5),
                                rs.getLong(6),
                                Objects.requireNonNull(rs.getString(7)),
                                Objects.requireNonNull(rs.getString(8)))),
                bigints(itemIds));
    }

    /** An approval, or a discussion that somebody started on the changes. The ids of both come from one sequence. */
    @Override
    public List<StoredReview> reviews(Collection<Long> reviewIds) {
        return jdbc.query(
                """
                SELECT review.id,review.change_id,review.erased,u.provider_id,u.native_id::text FROM (
                    SELECT a.id,a.merge_request_id AS change_id,m.authored_text_erased AS erased,a.user_id
                    FROM gitlab.approval a JOIN gitlab.merge_request m ON m.id=a.merge_request_id
                    UNION ALL SELECT n.discussion_id,n.merge_request_id,n.authored_text_erased OR m.authored_text_erased,n.author_id
                    FROM
                """ + STARTING_NOTES + """
                ) review LEFT JOIN "user" u ON u.id=review.user_id WHERE review.id=ANY(?)
                """,
                (rs, row) -> {
                    @Nullable String author = rs.getString(5);
                    return new StoredReview(
                            rs.getLong(1),
                            rs.getLong(2),
                            rs.getBoolean(3),
                            author == null ? null : person(rs.getLong(4), author));
                },
                bigints(reviewIds));
    }

    /** With a discussion whose first author is erased: nobody can say any more whether it was the merge request's own. */
    @Override
    public List<Long> reviewsOf(Collection<Long> changeIds) {
        return ids("""
                SELECT id FROM (SELECT id,merge_request_id FROM gitlab.approval
                    UNION ALL SELECT n.discussion_id,n.merge_request_id FROM
                """ + STARTING_NOTES + """
                        AND (n.author_id IS NULL OR n.author_id IS DISTINCT FROM m.author_id)
                ) review WHERE merge_request_id=ANY(?)
                """, changeIds);
    }

    @Override
    public List<Long> changesWrittenBy(Collection<Long> userIds) {
        var users = bigints(userIds);
        return jdbc.query("""
                SELECT DISTINCT mc.merge_request_id FROM gitlab.merge_request_commit mc WHERE mc.commit_id IN (
                    SELECT id FROM git_commit WHERE author_id=ANY(?)
                    UNION ALL SELECT id FROM git_commit WHERE committer_id=ANY(?) AND author_id IS NULL
                        AND author_email<>'' AND lower(author_email)=lower(committer_email)
                    UNION ALL SELECT commit_id FROM commit_contributor
                    WHERE user_id=ANY(?) AND role IN ('AUTHOR','CO_AUTHOR'))
                """, (rs, row) -> rs.getLong(1), users, users, users);
    }

    @Override
    public List<Long> changesWithErasedCommitAuthor(Collection<Long> changeIds) {
        return ids("""
                SELECT DISTINCT mc.merge_request_id FROM gitlab.merge_request_commit mc
                JOIN git_commit c ON c.id=mc.commit_id WHERE mc.merge_request_id=ANY(?) AND c.authored_text_erased
                """, changeIds);
    }

    @Override
    public List<Long> changesWithUnlinkedCommitAuthor(Collection<Long> changeIds) {
        return ids("""
                SELECT DISTINCT mc.merge_request_id FROM gitlab.merge_request_commit mc
                JOIN git_commit c ON c.id=mc.commit_id WHERE mc.merge_request_id=ANY(?) AND
                """ + UNLINKED_COMMIT, changeIds);
    }

    private static String union(Set<Part> parts) {
        return parts.stream().map(ROLES::get).collect(Collectors.joining(" UNION ALL "));
    }

    private List<Long> ids(String sql, Collection<Long> asked) {
        return jdbc.query(sql, (rs, row) -> rs.getLong(1), bigints(asked));
    }

    private static PersonIdentity person(long providerId, String nativeId) {
        return new PersonIdentity(providerId, nativeId, null);
    }

    private static SqlArrayValue bigints(Collection<Long> ids) {
        return new SqlArrayValue("bigint", ids.toArray());
    }
}
