package de.tum.cit.aet.hephaestus.core.privacy;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Copies each erasure restriction to every equivalent provider row that lacks it. Before #6185 an erasure wrote the
 * restriction only on the provider row it named, and an alias that already existed kept none. The erasure triggers
 * match a restriction by exact provider row, so every alias must carry it.
 */
public class RestrictionAliasBackfillChange implements CustomTaskChange {

    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Restriction aliases require a JDBC database");
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection.getUnderlyingConnection(), true));
        try {
            for (long provider : jdbc.query(
                    "SELECT DISTINCT p.id FROM identity_provider p JOIN identity_provider q ON q.type = p.type"
                            + " AND q.id <> p.id JOIN identity_restriction r ON r.provider_id = q.id ORDER BY p.id",
                    (rs, row) -> rs.getLong(1))) {
                IdentityRestrictionService.inheritProviderControls(jdbc, provider);
            }
        } catch (RuntimeException exception) {
            throw new CustomChangeException("Restriction aliases could not be copied", exception);
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Copied each erasure restriction to its equivalent provider rows";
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
