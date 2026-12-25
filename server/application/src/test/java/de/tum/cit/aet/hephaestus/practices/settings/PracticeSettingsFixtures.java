package de.tum.cit.aet.hephaestus.practices.settings;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The practice settings of a workspace as the database holds them, for tests that do not go through a settings page. */
public final class PracticeSettingsFixtures {

    private PracticeSettingsFixtures() {}

    /** Stores Automatic as the default with copies on the work. A workspace with no default posts no copy there. */
    public static void automaticWithWorkCopy(long workspaceId) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE workspace SET practice_default_feedback_mode='AUTOMATIC', work_copy_enabled=true WHERE id=?",
                        workspaceId);
    }

    public static void workCopyOff(long workspaceId) {
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE workspace SET work_copy_enabled=false WHERE id=?", workspaceId);
    }

    /** @param mode the stored default, or null for a workspace that never chose one */
    public static void defaultMode(long workspaceId, @Nullable String mode) {
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE workspace SET practice_default_feedback_mode=? WHERE id=?", mode, workspaceId);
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
