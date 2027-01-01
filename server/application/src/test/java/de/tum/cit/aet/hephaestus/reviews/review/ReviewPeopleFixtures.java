package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The people whose work a review is about, written in the review's workspace as the recorder writes them. The practices
 * that the review has by then get the role that their pinned definition names.
 */
public final class ReviewPeopleFixtures {
    private ReviewPeopleFixtures() {}

    public static void author(JdbcTemplate jdbc, UUID review, long account) {
        var workspace = jdbc.queryForObject("SELECT workspace_id FROM review WHERE id=?", Long.class, review);
        if (workspace == null) throw new IllegalStateException("The review has no workspace: " + review);
        name(jdbc, workspace, review, account, AboutRole.AUTHOR);
    }

    /** For job fixtures that otherwise use practices about nobody. */
    public static void authorOfAllPractices(JdbcTemplate jdbc, long workspace, UUID review, long account) {
        WorkspaceTestFixtures.inWorkspace(jdbc, workspace, bound -> bound.update("""
            WITH pinned AS (
              UPDATE review_practice SET about='AUTHOR' WHERE workspace_id=? AND review_id=?
              RETURNING workspace_id, review_id, about
            )
            INSERT INTO review_person(workspace_id,review_id,account_id,role)
            SELECT DISTINCT workspace_id,review_id,?,about FROM pinned ON CONFLICT DO NOTHING
            """, workspace, review, account));
    }

    public static void name(JdbcTemplate jdbc, long workspace, UUID review, long account, AboutRole role) {
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace,
                bound -> bound.update("""
                    WITH pinned AS (
                      UPDATE review_practice p SET about=v.definition->>'about' FROM practice_version v
                      WHERE p.workspace_id=? AND p.review_id=? AND v.workspace_id=p.workspace_id AND v.id=p.practice_version_id
                    )
                    INSERT INTO review_person(workspace_id,review_id,account_id,role) VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                    """, workspace, review, workspace, review, account, role.name()));
    }
}
