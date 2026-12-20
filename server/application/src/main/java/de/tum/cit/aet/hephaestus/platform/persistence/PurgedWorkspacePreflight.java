package de.tum.cit.aet.hephaestus.platform.persistence;

import java.sql.SQLException;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomPreconditionErrorException;
import liquibase.precondition.CustomPrecondition;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs the scope of the one-time cleanup before Liquibase checks for retained references.
 * The application suppresses Liquibase's informational messages, including PostgreSQL notices.
 */
public final class PurgedWorkspacePreflight implements CustomPrecondition {

    private static final Logger log = LoggerFactory.getLogger(PurgedWorkspacePreflight.class);

    private @Nullable String countsQuery;

    /** Liquibase supplies the query from the same changelog as the deletes. */
    public void setCountsQuery(String countsQuery) {
        this.countsQuery = countsQuery;
    }

    @Override
    public void check(Database database) throws CustomPreconditionErrorException {
        if (!(database.getConnection() instanceof JdbcConnection connection)) {
            throw new CustomPreconditionErrorException("Workspace cleanup requires a JDBC connection.");
        }
        if (countsQuery == null || countsQuery.isBlank()) {
            throw new CustomPreconditionErrorException("Workspace cleanup requires the row count query.");
        }
        try (var statement = connection.getUnderlyingConnection().prepareStatement(countsQuery);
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
