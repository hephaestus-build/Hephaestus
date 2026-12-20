package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestrictionService;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.SqlArrayValue;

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
            // Each erasure that exists before this step is copied to the rows equivalent to its own provider row. A
            // copy
            // is no source: rows under two different paths, each equivalent to a bare origin, never relay an erasure.
            List<UUID> erasures = jdbc.query(
                    "SELECT id FROM identity_restriction WHERE kind = 'ERASED'",
                    (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)));
            List<Long> restricted = jdbc.query(
                    "SELECT DISTINCT provider_id FROM identity_restriction WHERE kind = 'ERASED' ORDER BY provider_id",
                    (rs, row) -> rs.getLong(1));
            var originals = new SqlArrayValue("uuid", erasures.toArray());
            for (long provider : restricted) {
                List<Long> aliases;
                try {
                    aliases = IdentityRestrictionService.equivalentProviders(jdbc, provider);
                } catch (IllegalStateException noOrigin) {
                    // A provider row without a valid origin is equivalent to no other row: it has no alias to fill.
                    continue;
                }
                for (long alias : aliases) jdbc.update("""
                            INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind,active_request_id)
                            SELECT gen_random_uuid(),?,provider_user_key,team_key,kind,active_request_id
                            FROM identity_restriction WHERE provider_id = ? AND kind = 'ERASED' AND id = ANY(?)
                            ON CONFLICT(provider_id,provider_user_key,team_key,kind) DO NOTHING
                            """, alias, provider, originals);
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
