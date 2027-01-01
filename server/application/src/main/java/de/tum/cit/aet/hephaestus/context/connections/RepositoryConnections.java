package de.tum.cit.aet.hephaestus.context.connections;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The choice can predate the first import. A pause keeps both the choice and the imported work. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class RepositoryConnections implements WorkspaceBoundPurge {
    private final JdbcClient jdbc;

    // A write holds the same root for share, including when a different connection owns the pause.
    private void lock(long workspace, long server, long nativeId) {
        jdbc.sql("""
                SELECT id FROM item WHERE workspace_id=? AND server_id=? AND native_number=?
                    AND kind IN ('github.repository','gitlab.project') ORDER BY id FOR UPDATE
                """).params(workspace, server, nativeId).query(Long.class).list();
    }

    /** The caller holds the workspace for update. Clear the previous choice before setting another. */
    public void choose(long workspace, long server, long nativeId, @Nullable Long connection) {
        lock(workspace, server, nativeId);
        jdbc.sql("""
                DELETE FROM repository_connection WHERE workspace_id=? AND server_id=? AND native_id=?
                    AND chosen AND paused_at IS NULL
                """).params(workspace, server, nativeId).update();
        jdbc.sql("""
                UPDATE repository_connection SET chosen=false WHERE workspace_id=? AND server_id=? AND native_id=?
                    AND chosen AND paused_at IS NOT NULL
                """).params(workspace, server, nativeId).update();
        if (connection != null) {
            jdbc.sql("""
                    INSERT INTO repository_connection(workspace_id, server_id, native_id, connection_id, chosen)
                    VALUES (?,?,?,?,true) ON CONFLICT (workspace_id, server_id, native_id, connection_id)
                    DO UPDATE SET chosen=true
                    """).params(workspace, server, nativeId, connection).update();
        }
    }

    public void pause(long workspace, long server, long nativeId, long connection) {
        lock(workspace, server, nativeId);
        jdbc.sql("""
                INSERT INTO repository_connection(workspace_id, server_id, native_id, connection_id, paused_at)
                VALUES (?,?,?,?,statement_timestamp()) ON CONFLICT (workspace_id, server_id, native_id, connection_id)
                DO UPDATE SET paused_at=EXCLUDED.paused_at WHERE repository_connection.paused_at IS NULL
                """).params(workspace, server, nativeId, connection).update();
    }

    public void resume(long workspace, long server, long nativeId, long connection) {
        lock(workspace, server, nativeId);
        jdbc.sql("""
                DELETE FROM repository_connection WHERE workspace_id=? AND server_id=? AND native_id=?
                    AND connection_id=? AND NOT chosen
                """).params(workspace, server, nativeId, connection).update();
        jdbc.sql("""
                UPDATE repository_connection SET paused_at=NULL WHERE workspace_id=? AND server_id=? AND native_id=?
                    AND connection_id=? AND paused_at IS NOT NULL
                """).params(workspace, server, nativeId, connection).update();
    }

    public void remove(long workspace, long server, long nativeId, long connection) {
        lock(workspace, server, nativeId);
        jdbc.sql("""
                DELETE FROM repository_connection WHERE workspace_id=? AND server_id=? AND native_id=? AND connection_id=?
                """).params(workspace, server, nativeId, connection).update();
    }

    /** Permanent erasure ends the preference. A temporary disconnect does not. */
    public void erase(long workspace, long connection) {
        jdbc.sql("DELETE FROM repository_connection WHERE workspace_id=? AND connection_id=?")
                .params(workspace, connection)
                .update();
    }

    @Override
    public void deleteBoundRows(long workspaceId) {
        jdbc.sql("DELETE FROM repository_connection WHERE workspace_id=?")
                .param(workspaceId)
                .update();
    }
}
