package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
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
import org.springframework.transaction.annotation.Transactional;

/** Who has a role on GitHub's issues and pull requests. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class GitHubWorkPeople implements ToolWorkPeople {
    private static final Map<Part, String> ROLES = Map.of(
            Part.AUTHOR,
            """
            SELECT id AS item_id,author_id AS user_id FROM github.issue
            UNION ALL SELECT id,author_id FROM github.pull_request
            """,
            Part.COMMENT,
            """
            SELECT issue_id AS item_id,author_id AS user_id FROM github.comment WHERE issue_id IS NOT NULL
            UNION ALL SELECT pull_request_id,author_id FROM github.comment WHERE pull_request_id IS NOT NULL
            """,
            Part.DIFF_COMMENT,
            "SELECT pull_request_id AS item_id,author_id AS user_id FROM github.review_comment",
            Part.REVIEW,
            "SELECT pull_request_id AS item_id,author_id AS user_id FROM github.review",
            Part.THREAD,
            "SELECT pull_request_id AS item_id,resolved_by_id AS user_id FROM github.review_thread",
            Part.COMMIT_AUTHOR,
            """
            SELECT pc.pull_request_id AS item_id,c.author_id AS user_id FROM github.pull_request_commit pc
            JOIN git_commit c ON c.id=pc.commit_id
            UNION ALL SELECT pc.pull_request_id,c.user_id FROM github.pull_request_commit pc
            JOIN commit_contributor c ON c.commit_id=pc.commit_id WHERE c.role<>'COMMITTER'
            """,
            Part.COMMITTER,
            """
            SELECT pc.pull_request_id AS item_id,c.committer_id AS user_id FROM github.pull_request_commit pc
            JOIN git_commit c ON c.id=pc.commit_id
            UNION ALL SELECT pc.pull_request_id,c.user_id FROM github.pull_request_commit pc
            JOIN commit_contributor c ON c.commit_id=pc.commit_id WHERE c.role='COMMITTER'
            """,
            Part.OTHER,
            """
            SELECT id AS item_id,merged_by_id AS user_id FROM github.pull_request
            UNION ALL SELECT id,closed_by_id FROM github.pull_request
            UNION ALL SELECT id,closed_by_id FROM github.issue
            UNION ALL SELECT issue_id,user_id FROM github.issue_assignee
            UNION ALL SELECT pull_request_id,user_id FROM github.pull_request_assignee
            UNION ALL SELECT pull_request_id,user_id FROM github.requested_reviewer
            UNION ALL SELECT pull_request_id,requested_by_id FROM github.requested_reviewer
            UNION ALL SELECT pull_request_id,requested_by_id FROM github.requested_team
            """);

    private final JdbcTemplate jdbc;

    @Override
    public List<Role> roles(Collection<Long> itemIds, Set<Part> parts) {
        if (parts.isEmpty()) return List.of();
        String roles = union(parts);
        return jdbc.query(
                "SELECT DISTINCT w.id,u.id,u.server_id,u.provider_user_key FROM github.issue w JOIN ("
                        + roles + ") r ON r.item_id=w.id JOIN provider_user u ON u.id=r.user_id WHERE w.id=ANY(?)"
                        + " UNION ALL SELECT DISTINCT w.id,u.id,u.server_id,u.provider_user_key FROM github.pull_request w JOIN ("
                        + roles + ") r ON r.item_id=w.id JOIN provider_user u ON u.id=r.user_id WHERE w.id=ANY(?)",
                (rs, row) -> new Role(
                        rs.getLong(1), rs.getLong(2), person(rs.getLong(3), Objects.requireNonNull(rs.getString(4)))),
                bigints(itemIds),
                bigints(itemIds));
    }

    @Override
    public List<Long> itemsNaming(Collection<Long> userIds) {
        return ids(
                "SELECT DISTINCT r.item_id FROM provider_user u JOIN (" + union(EnumSet.allOf(Part.class))
                        + ") r ON r.user_id=u.id WHERE u.id=ANY(?)",
                userIds);
    }

    @Override
    public List<StoredWork> stored(Collection<Long> itemIds) {
        return jdbc.query(
                """
                SELECT w.id,false AS change,w.authored_text_erased,r.id,r.server_id,r.native_id,s.type,s.server_url
                FROM github.issue w
                JOIN github.repository r ON r.id=w.repository_id JOIN integration_server_view s ON s.id=r.server_id
                WHERE w.id=ANY(?)
                UNION ALL
                SELECT w.id,true AS change,w.authored_text_erased,r.id,r.server_id,r.native_id,s.type,s.server_url
                FROM github.pull_request w
                JOIN github.repository r ON r.id=w.repository_id JOIN integration_server_view s ON s.id=r.server_id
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
                bigints(itemIds),
                bigints(itemIds));
    }

    @Override
    public List<StoredReview> reviews(Collection<Long> reviewIds) {
        return jdbc.query(
                """
                SELECT review.id,review.pull_request_id,review.authored_text_erased,pull.authored_text_erased,
                    u.server_id,u.provider_user_key
                FROM github.review review JOIN github.pull_request pull ON pull.id=review.pull_request_id
                LEFT JOIN provider_user u ON u.id=review.author_id WHERE review.id=ANY(?)
                """,
                (rs, row) -> {
                    @Nullable String author = rs.getString(6);
                    return new StoredReview(
                            rs.getLong(1),
                            rs.getLong(2),
                            rs.getBoolean(3) || rs.getBoolean(4),
                            author == null ? null : person(rs.getLong(5), author));
                },
                bigints(reviewIds));
    }

    @Override
    public List<Long> reviewsOf(Collection<Long> changeIds) {
        return ids(
                "SELECT r.id FROM github.pull_request p JOIN github.review r ON r.pull_request_id=p.id WHERE p.id=ANY(?)",
                changeIds);
    }

    @Override
    public List<Long> changesWrittenBy(Collection<Long> userIds) {
        return ids("""
                SELECT DISTINCT link.pull_request_id FROM provider_user u
                JOIN (
                    SELECT id AS commit_id,author_id AS user_id FROM git_commit
                    UNION ALL SELECT id,committer_id FROM git_commit WHERE author_id IS NULL
                        AND author_email<>'' AND lower(author_email)=lower(committer_email)
                    UNION ALL SELECT commit_id,user_id FROM commit_contributor WHERE role IN ('AUTHOR','CO_AUTHOR')
                ) written ON written.user_id=u.id
                JOIN github.pull_request_commit link ON link.commit_id=written.commit_id
                WHERE u.id=ANY(?)
                """, userIds);
    }

    @Override
    public List<Long> changesWithErasedCommitAuthor(Collection<Long> changeIds) {
        return ids("""
                SELECT DISTINCT w.id FROM github.pull_request w
                JOIN github.pull_request_commit pc ON pc.pull_request_id=w.id
                JOIN git_commit c ON c.id=pc.commit_id WHERE w.id=ANY(?) AND c.authored_text_erased
                """, changeIds);
    }

    @Override
    public List<Long> changesWithUnlinkedCommitAuthor(Collection<Long> changeIds) {
        return ids("""
                SELECT DISTINCT w.id FROM github.pull_request w
                JOIN github.pull_request_commit pc ON pc.pull_request_id=w.id
                JOIN git_commit c ON c.id=pc.commit_id WHERE w.id=ANY(?) AND
                """ + UNLINKED_COMMIT, changeIds);
    }

    private static String union(Set<Part> parts) {
        return parts.stream().map(ROLES::get).collect(Collectors.joining(" UNION ALL "));
    }

    private List<Long> ids(String sql, Collection<Long> asked) {
        return jdbc.query(sql, (rs, row) -> rs.getLong(1), bigints(asked));
    }

    private static PersonIdentity person(long serverId, String nativeId) {
        return new PersonIdentity(serverId, nativeId, null);
    }

    private static SqlArrayValue bigints(Collection<Long> ids) {
        return new SqlArrayValue("bigint", ids.toArray());
    }
}
