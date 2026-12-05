package de.tum.cit.aet.hephaestus.core.privacy;

import java.util.TreeSet;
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
 * match a restriction by exact provider row, so every alias must carry it. A public-activity objection is not copied:
 * #6185 needs only erasures, and lifting an objection clears only the identity's own provider row.
 */
public class RestrictionAliasBackfillChange implements CustomTaskChange {

    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Restriction aliases require a JDBC database");
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection.getUnderlyingConnection(), true));
        try {
            // Each alias of an erased identity's provider row inherits the erasures of its equivalent rows.
            var aliases = new TreeSet<Long>();
            for (long provider : jdbc.query(
                    "SELECT DISTINCT provider_id FROM identity_restriction WHERE kind = 'ERASED' ORDER BY provider_id",
                    (rs, row) -> rs.getLong(1))) {
                try {
                    aliases.addAll(IdentityRestrictionService.equivalentProviders(jdbc, provider));
                } catch (IllegalStateException noOrigin) {
                    // A provider row without a valid origin is equivalent to no other row: it has no alias to fill.
                }
            }
            for (long alias : aliases) IdentityRestrictionService.inheritErasures(jdbc, alias);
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
