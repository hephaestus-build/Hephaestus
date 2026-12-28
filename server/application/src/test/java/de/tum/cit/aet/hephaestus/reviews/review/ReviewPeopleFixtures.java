package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The people whose work a review is about, written in the review's workspace as the recorder writes them. The practices
 * that the review has by then get the role that their pinned definition names.
 */
public final class ReviewPeopleFixtures {
    private ReviewPeopleFixtures() {}

    public static void author(JdbcTemplate jdbc, UUID review, long account) {
        name(jdbc, review, account, AboutRole.AUTHOR);
    }

    public static void name(JdbcTemplate jdbc, UUID review, long account, AboutRole role) {
        var workspace = jdbc.queryForObject("SELECT workspace_id FROM review WHERE id=?", Long.class, review);
        if (workspace == null) throw new IllegalStateException("The review has no workspace: " + review);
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
