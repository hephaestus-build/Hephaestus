package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.commands.spi.SendPermission;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.Objects;

/** The switches of Mentoring as the database holds them, for tests that do not go through a settings page. */
public final class MentoringSwitchFixtures {

    private MentoringSwitchFixtures() {}

    /** Every switch is on and never was off. */
    public static MentoringPermission allOn() {
        var permission = mock(MentoringPermission.class);
        lenient().when(permission.ask(any())).thenReturn(SendPermission.Answer.FREE);
        lenient().when(permission.hold(any())).thenReturn(SendPermission.Answer.FREE);
        return permission;
    }

    /** Hephaestus may write where others read, which a new connection does not allow. */
    public static void allowShared(long workspaceId, long connectionId) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO mentoring_connection (connection_id, workspace_id, shared_enabled) VALUES (?, ?, true)
                ON CONFLICT (connection_id) DO UPDATE SET shared_enabled = true
                """, connectionId, workspaceId);
    }

    /** Shared conversations are on in the workspace, and were turned off this number of times. */
    public static void sharedTimesOff(long workspaceId, long times) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO mentoring_settings (workspace_id, shared_enabled, shared_off_count) VALUES (?, true, ?)
                ON CONFLICT (workspace_id) DO UPDATE
                SET shared_enabled = true, shared_off_count = EXCLUDED.shared_off_count
                """, workspaceId, times);
    }

    public static long sharedTimesOff(long workspaceId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT coalesce(max(shared_off_count), 0) FROM mentoring_settings WHERE workspace_id = ?",
                        Long.class,
                        workspaceId));
    }

    public static void turnSharedOff(long workspaceId) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO mentoring_settings AS s (workspace_id, shared_enabled, shared_off_count) VALUES (?, false, 1)
                ON CONFLICT (workspace_id) DO UPDATE SET shared_enabled = false, shared_off_count = s.shared_off_count + 1
                """, workspaceId);
    }

    public static void setPrivate(long workspaceId, boolean enabled) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO mentoring_settings (workspace_id, private_enabled) VALUES (?, ?)
                ON CONFLICT (workspace_id) DO UPDATE SET private_enabled = EXCLUDED.private_enabled
                """, workspaceId, enabled);
    }

    public static void setPrivateOnConnection(long workspaceId, long connectionId, boolean enabled) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO mentoring_connection (connection_id, workspace_id, private_enabled) VALUES (?, ?, ?)
                ON CONFLICT (connection_id) DO UPDATE SET private_enabled = EXCLUDED.private_enabled
                """, connectionId, workspaceId, enabled);
    }

    /** Mentoring in the organization of this workspace. */
    public static void setOrganization(long workspaceId, boolean enabled) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO mentoring_organization (organization_id, enabled)
                SELECT organization_id, ? FROM workspace WHERE id = ?
                ON CONFLICT (organization_id) DO UPDATE SET enabled = EXCLUDED.enabled
                """, enabled, workspaceId);
    }

    public static boolean shared(long workspaceId) {
        return Boolean.TRUE.equals(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT coalesce(bool_and(shared_enabled), true) FROM mentoring_settings WHERE workspace_id = ?",
                        Boolean.class,
                        workspaceId));
    }
}
