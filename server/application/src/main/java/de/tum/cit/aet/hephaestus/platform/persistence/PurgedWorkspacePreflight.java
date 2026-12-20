package de.tum.cit.aet.hephaestus.platform.persistence;

import java.sql.SQLException;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomPreconditionErrorException;
import liquibase.precondition.CustomPrecondition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs the scope of the one-time cleanup before Liquibase checks for retained references.
 * The application suppresses Liquibase's informational messages, including PostgreSQL notices.
 */
public final class PurgedWorkspacePreflight implements CustomPrecondition {

    private static final Logger log = LoggerFactory.getLogger(PurgedWorkspacePreflight.class);

    private static final String COUNTS = """
        WITH purged AS (SELECT id FROM workspace WHERE status = 'PURGED')
        SELECT 'connection_audit' AS store, count(*) AS rows_to_delete
                FROM connection_audit WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'connection_activity' AS store, count(*) AS rows_to_delete
                FROM connection_activity WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'sync_job' AS store, count(*) AS rows_to_delete
                FROM sync_job WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'slack_channel_consent_event' AS store, count(*) AS rows_to_delete
                FROM slack_channel_consent_event WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'work_copy_generation' AS store, count(*) AS rows_to_delete
                FROM work_copy_generation WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'mcp_client_grant' AS store, count(*) AS rows_to_delete
                FROM mcp_client_grant WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'agent_action' AS store, count(*) AS rows_to_delete
                FROM agent_action WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'item_event' AS store, count(*) AS rows_to_delete
                FROM item_event WHERE workspace_id IN (SELECT id FROM purged)
        UNION ALL
        SELECT 'item' AS store, count(*) AS rows_to_delete
                FROM item WHERE workspace_id IN (SELECT id FROM purged)
        """;

    @Override
    public void check(Database database) throws CustomPreconditionErrorException {
        if (!(database.getConnection() instanceof JdbcConnection connection)) {
            throw new CustomPreconditionErrorException("Workspace cleanup requires a JDBC connection.");
        }
        try (var statement = connection.getUnderlyingConnection().prepareStatement(COUNTS);
                var counts = statement.executeQuery()) {
            while (counts.next()) {
                log.info(
                        "Workspace cleanup preflight: {} rows={}",
                        counts.getString("store"),
                        counts.getLong("rows_to_delete"));
            }
        } catch (SQLException failure) {
            throw new CustomPreconditionErrorException("Could not count the rows for workspace cleanup.", failure);
        }
    }
}
