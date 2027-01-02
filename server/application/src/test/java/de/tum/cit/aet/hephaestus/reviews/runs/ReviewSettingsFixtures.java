package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.UpdateReviewSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import org.springframework.jdbc.core.JdbcTemplate;

/** The review settings of a workspace as the database holds them, for tests that do not go through a settings page. */
public final class ReviewSettingsFixtures {

    private ReviewSettingsFixtures() {}

    /**
     * The row that a new workspace gets from its creation. A test that inserts its workspace itself calls this in the
     * same transaction.
     */
    public static void row(JdbcTemplate jdbc, long workspaceId) {
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspaceId,
                bound -> bound.update(
                        "INSERT INTO review_settings (workspace_id, version) VALUES (?, 0) ON CONFLICT DO NOTHING",
                        workspaceId));
    }

    public static ReviewWorkspace replace(
            ReviewSettingsService settings, ReviewWorkspace workspace, WorkspaceReviewScope scope) {
        return WorkFixtures.inWorkspace(workspace.id(), () -> {
            var tag = settings.getSettings(workspace.context()).etag();
            settings.update(
                    workspace.context(),
                    new UpdateReviewSettingsRequestDTO(PracticeReviewCoverageService.toWire(scope), null),
                    EntityTagPrecondition.parse(tag));
            return workspace;
        });
    }

    public static void select(long workspaceId, ReviewScopeMode repositories, ReviewScopeMode people) {
        var jdbc = PostgreSQLTestContainer.ownerJdbc();
        row(jdbc, workspaceId);
        jdbc.update(
                "UPDATE review_settings SET review_scope_repositories=?, review_scope_people=? WHERE workspace_id=?",
                repositories.name(),
                people.name(),
                workspaceId);
    }
}
