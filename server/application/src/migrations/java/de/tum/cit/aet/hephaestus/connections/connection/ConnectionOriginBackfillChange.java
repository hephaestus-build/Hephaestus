package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/** Fills the comparison key of each server address with the parser that a live connection uses. */
public final class ConnectionOriginBackfillChange implements CustomTaskChange {
    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Connection origins require a JDBC database");
        List<Long> withoutOrigin = new ArrayList<>();
        var jdbc = connection.getUnderlyingConnection();
        try (var reader = jdbc.prepareStatement(
                        "SELECT id, server_url FROM public.connection WHERE origin IS NULL AND server_url IS NOT NULL"
                                + " ORDER BY id");
                var rows = reader.executeQuery();
                var writer = jdbc.prepareStatement("UPDATE public.connection SET origin = ? WHERE id = ?")) {
            while (rows.next()) {
                long id = rows.getLong(1);
                var origin = ScmOrigin.of(rows.getString(2));
                if (origin.isEmpty()) {
                    withoutOrigin.add(id);
                    continue;
                }
                writer.setString(1, origin.get());
                writer.setLong(2, id);
                writer.addBatch();
            }
            writer.executeBatch();
        } catch (SQLException exception) {
            throw new CustomChangeException("Connection origins could not be stored", exception);
        }
        // An address can hold a credential, so the message names only the rows.
        if (!withoutOrigin.isEmpty())
            throw new CustomChangeException("The server address of these connections is not a valid URL: "
                    + withoutOrigin + ". This change was not applied. Restore the backup, correct these connections in"
                    + " the previous release, then upgrade again.");
    }

    @Override
    public String getConfirmationMessage() {
        return "Stored the origin of each connection's server address";
    }

    @Override
    public void setUp() {}

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {}

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
