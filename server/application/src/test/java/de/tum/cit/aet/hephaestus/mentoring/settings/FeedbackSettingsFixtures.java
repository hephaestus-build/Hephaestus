package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/** The feedback settings of a workspace as the database holds them, for tests that do not go through a settings page. */
public final class FeedbackSettingsFixtures {

    private FeedbackSettingsFixtures() {}

    /**
     * The row that a new workspace gets from its creation. A test that inserts its workspace itself calls this in the
     * same transaction.
     */
    public static void row(JdbcTemplate jdbc, long workspaceId) {
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspaceId,
                bound -> bound.update(
                        "INSERT INTO feedback_settings (workspace_id, version) VALUES (?, 0) ON CONFLICT DO NOTHING",
                        workspaceId));
    }

    /** Sending is active, and was paused this number of times. */
    public static void pauses(long workspaceId, long count) {
        row(PostgreSQLTestContainer.ownerJdbc(), workspaceId);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE feedback_settings SET delivery_status='ACTIVE', pause_count=? WHERE workspace_id=?",
                        count,
                        workspaceId);
    }

    public static void pause(long workspaceId) {
        row(PostgreSQLTestContainer.ownerJdbc(), workspaceId);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE feedback_settings SET delivery_status='PAUSED', pause_count=pause_count+1"
                                + " WHERE workspace_id=?",
                        workspaceId);
    }

    public static long pauseCount(long workspaceId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT pause_count FROM feedback_settings WHERE workspace_id=?", Long.class, workspaceId));
    }

    public static String deliveryStatus(long workspaceId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT delivery_status FROM feedback_settings WHERE workspace_id=?",
                        String.class,
                        workspaceId));
    }
}
