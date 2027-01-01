package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The switches of Mentoring. A level has a row only after its first change. A change binds its workspace, or row
 * security refuses it. A read needs no bound owner.
 */
@Repository
@RequiredArgsConstructor
@WorkspaceAgnostic("The switch of an organization covers its workspaces; each other statement names its workspace")
class MentoringSwitchRepository {
    /** One lock for the switches of an organization. A send takes it shared, and a change takes it alone. */
    private static final String LOCK_KEY = "hashtextextended('mentoring-switches:' || current_organization()::text, 0)";

    private final JdbcClient jdbc;

    /** Empty when the workspace is gone or belongs to another organization. */
    @Transactional(readOnly = true)
    public Optional<MentoringSwitches> read(long workspaceId, @Nullable Long connectionId) {
        return jdbc.sql("SELECT * FROM public.mentoring_switches(:workspace, :connection::bigint)")
                .param("workspace", workspaceId)
                .param("connection", connectionId)
                .query((row, _) -> new MentoringSwitches(
                        row.getBoolean("organization_on"),
                        row.getBoolean("workspace_shared"),
                        row.getBoolean("workspace_private"),
                        row.getObject("connection_shared", Boolean.class),
                        row.getObject("connection_private", Boolean.class),
                        row.getLong("shared_off_count"),
                        row.getLong("private_off_count")))
                .optional();
    }

    @Transactional(readOnly = true)
    public boolean readOrganization() {
        return jdbc.sql("""
                        SELECT coalesce((SELECT enabled FROM mentoring_organization
                                         WHERE organization_id = current_organization()), true)
                        """).query(Boolean.class).single();
    }

    /** No switch changes until the running transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold() {
        jdbc.sql("SELECT true FROM pg_advisory_xact_lock_shared(" + LOCK_KEY + ")")
                .query(Boolean.class)
                .single();
    }

    /** Waits for each send that read the switches and did not yet record its start. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock() {
        jdbc.sql("SELECT true FROM pg_advisory_xact_lock(" + LOCK_KEY + ")")
                .query(Boolean.class)
                .single();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void changeOrganization(boolean enabled) {
        jdbc.sql("""
                        INSERT INTO mentoring_organization AS o (organization_id, enabled, off_count)
                        VALUES (current_organization(), :enabled, CASE WHEN :enabled THEN 0 ELSE 1 END)
                        ON CONFLICT (organization_id) DO UPDATE SET enabled = EXCLUDED.enabled,
                            off_count = o.off_count + CASE WHEN o.enabled AND NOT EXCLUDED.enabled THEN 1 ELSE 0 END
                        """).param("enabled", enabled).update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void changeWorkspace(long workspaceId, Conversations which, boolean enabled) {
        String name = column(which);
        jdbc.sql("""
                        INSERT INTO mentoring_settings AS s (workspace_id, %1$s_enabled, %1$s_off_count)
                        VALUES (:workspace, :enabled, CASE WHEN :enabled THEN 0 ELSE 1 END)
                        ON CONFLICT (workspace_id) DO UPDATE SET %1$s_enabled = EXCLUDED.%1$s_enabled,
                            %1$s_off_count = s.%1$s_off_count
                                + CASE WHEN s.%1$s_enabled AND NOT EXCLUDED.%1$s_enabled THEN 1 ELSE 0 END
                        """.formatted(name))
                .param("workspace", workspaceId)
                .param("enabled", enabled)
                .update();
    }

    /** @param before what the connection had: a switch that was already off is not turned off again */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changeConnection(
            long workspaceId, long connectionId, Conversations which, boolean before, boolean enabled) {
        String name = column(which);
        jdbc.sql("""
                        INSERT INTO mentoring_connection AS c (connection_id, workspace_id, %1$s_enabled, %1$s_off_count)
                        VALUES (:connection, :workspace, :enabled, CASE WHEN :turnedOff THEN 1 ELSE 0 END)
                        ON CONFLICT (connection_id) DO UPDATE SET %1$s_enabled = EXCLUDED.%1$s_enabled,
                            %1$s_off_count = c.%1$s_off_count + EXCLUDED.%1$s_off_count
                        WHERE c.workspace_id = EXCLUDED.workspace_id
                        """.formatted(name))
                .param("connection", connectionId)
                .param("workspace", workspaceId)
                .param("enabled", enabled)
                .param("turnedOff", before && !enabled)
                .update();
    }

    private static String column(Conversations which) {
        return which == Conversations.SHARED ? "shared" : "private";
    }
}
