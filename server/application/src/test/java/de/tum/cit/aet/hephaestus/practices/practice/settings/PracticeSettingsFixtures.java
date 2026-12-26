package de.tum.cit.aet.hephaestus.practices.practice.settings;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** The practice settings of a workspace as the database holds them, for tests that do not go through a settings page. */
public final class PracticeSettingsFixtures {

    private PracticeSettingsFixtures() {}

    /**
     * The empty row that a new workspace gets from its creation. A test that inserts its workspace itself calls this in
     * the same transaction.
     */
    public static void row(JdbcTemplate jdbc, long workspaceId) {
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspaceId,
                bound -> bound.update(
                        "INSERT INTO practice_settings (workspace_id, version) VALUES (?, 0) ON CONFLICT DO NOTHING",
                        workspaceId));
    }

    /** Stores Automatic as the default with copies on the work. A workspace with no default posts no copy there. */
    public static void automaticWithWorkCopy(long workspaceId) {
        row(PostgreSQLTestContainer.ownerJdbc(), workspaceId);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE practice_settings SET default_feedback_mode='AUTOMATIC', work_copy_enabled=true"
                                + " WHERE workspace_id=?",
                        workspaceId);
    }

    public static void workCopyOff(long workspaceId) {
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE practice_settings SET work_copy_enabled=false WHERE workspace_id=?", workspaceId);
    }

    /** @param mode the stored default, or null for a workspace that never chose one */
    public static void defaultMode(long workspaceId, @Nullable String mode) {
        row(PostgreSQLTestContainer.ownerJdbc(), workspaceId);
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE practice_settings SET default_feedback_mode=? WHERE workspace_id=?", mode, workspaceId);
    }

    /** The time of the catalog copy in each stored row of the workspace, with null for a row without a copy. */
    public static List<@Nullable Instant> catalogInstallations(long workspaceId) {
        return PostgreSQLTestContainer.ownerJdbc()
                .query(
                        "SELECT catalog_installed_at FROM practice_settings WHERE workspace_id=?",
                        (rows, index) -> {
                            var stored = rows.getTimestamp(1);
                            return stored == null ? null : stored.toInstant();
                        },
                        workspaceId);
    }
}
