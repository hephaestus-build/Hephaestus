package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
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

/** The tools that still store their work in the shared tables. The last tool with its own tables removes this class. */
@Component
@RequiredArgsConstructor
class SharedToolWorkPeople implements ToolWorkPeople {
    private static final Map<Part, String> ROLES = Map.of(
            Part.AUTHOR,
            "SELECT id AS item_id,author_id AS user_id FROM issue",
            Part.COMMENT,
            "SELECT issue_id AS item_id,author_id AS user_id FROM issue_comment",
            Part.DIFF_COMMENT,
            "SELECT pull_request_id AS item_id,author_id AS user_id FROM pull_request_review_comment",
            Part.REVIEW,
            "SELECT pull_request_id AS item_id,author_id AS user_id FROM pull_request_review",
            Part.THREAD,
            "SELECT pull_request_id AS item_id,resolved_by_id AS user_id FROM pull_request_review_thread",
            Part.COMMIT_AUTHOR,
            """
            SELECT cp.pull_request_id AS item_id,c.author_id AS user_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
            UNION ALL SELECT cp.pull_request_id,c.user_id FROM commit_pull_request cp JOIN commit_contributor c ON c.commit_id=cp.commit_id WHERE c.role<>'COMMITTER'
            """,
            Part.COMMITTER,
            """
            SELECT cp.pull_request_id AS item_id,c.committer_id AS user_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
            UNION ALL SELECT cp.pull_request_id,c.user_id FROM commit_pull_request cp JOIN commit_contributor c ON c.commit_id=cp.commit_id WHERE c.role='COMMITTER'
            """,
            Part.OTHER,
            """
            SELECT id AS item_id,merged_by_id AS user_id FROM issue
            UNION ALL SELECT id,closed_by_id FROM issue
            UNION ALL SELECT issue_id,user_id FROM issue_assignee
            UNION ALL SELECT pull_request_id,user_id FROM pull_request_requested_reviewers
            UNION ALL SELECT pull_request_id,requested_by_id FROM pull_request_requested_reviewers
            UNION ALL SELECT pull_request_id,requested_by_id FROM pull_request_requested_team
            """);

    private final JdbcTemplate jdbc;

    // The condition is on the key of the union: a condition on a joined issue does not reach every commit branch.
    @Override
    public List<Role> roles(Collection<Long> itemIds, Set<Part> parts) {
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
                SELECT i.id,i.issue_type='PULL_REQUEST',i.authored_text_erased,r.id,r.provider_id,r.native_id,p.type,p.server_url
                FROM issue i LEFT JOIN repository r ON r.id=i.repository_id
                LEFT JOIN identity_provider_view p ON p.id=r.provider_id WHERE i.id=ANY(?)
                """,
                (rs, row) -> {
                    long repositoryId = rs.getLong(4);
                    var place = rs.wasNull()
                            ? null
                            : new Place(
                                    repositoryId,
                                    rs.getLong(5),
                                    rs.getLong(6),
                                    Objects.requireNonNull(rs.getString(7)),
                                    Objects.requireNonNull(rs.getString(8)));
                    return new StoredWork(rs.getLong(1), rs.getBoolean(2), rs.getBoolean(3), place);
                },
                bigints(itemIds));
    }

    @Override
    public List<StoredReview> reviews(Collection<Long> reviewIds) {
        return jdbc.query(
                """
                SELECT review.id,review.pull_request_id,review.authored_text_erased OR pull.authored_text_erased,u.provider_id,u.native_id::text
                FROM pull_request_review review JOIN issue pull ON pull.id=review.pull_request_id
                LEFT JOIN "user" u ON u.id=review.author_id WHERE review.id=ANY(?)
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

    @Override
    public List<Long> reviewsOf(Collection<Long> changeIds) {
        return ids("SELECT id FROM pull_request_review WHERE pull_request_id=ANY(?)", changeIds);
    }

    @Override
    public List<Long> changesWrittenBy(Collection<Long> userIds) {
        var users = bigints(userIds);
        return jdbc.query("""
                SELECT DISTINCT cp.pull_request_id FROM commit_pull_request cp WHERE cp.commit_id IN (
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
                SELECT DISTINCT cp.pull_request_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
                WHERE cp.pull_request_id=ANY(?) AND c.authored_text_erased
                """, changeIds);
    }

    @Override
    public List<Long> changesWithUnlinkedCommitAuthor(Collection<Long> changeIds) {
        return ids("""
                SELECT DISTINCT cp.pull_request_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
                WHERE cp.pull_request_id=ANY(?) AND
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
