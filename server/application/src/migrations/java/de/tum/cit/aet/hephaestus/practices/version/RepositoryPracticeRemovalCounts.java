package de.tum.cit.aet.hephaestus.practices.version;

import java.sql.SQLException;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Liquibase does not forward PostgreSQL warnings to the server log. Count only after the reference check passes. */
public final class RepositoryPracticeRemovalCounts implements CustomTaskChange {
    private static final Logger log = LoggerFactory.getLogger(RepositoryPracticeRemovalCounts.class);

    private @Nullable String kinds;

    /** The item kinds whose practices the change set deletes, with a comma between them. Liquibase sets it. */
    public void setKinds(String kinds) {
        this.kinds = kinds;
    }

    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Counting repository and file practices requires a JDBC connection.");
        try (var statement = connection.getUnderlyingConnection().prepareStatement("""
                    SELECT count(*) FILTER (WHERE p.catalog_slug IS NULL) AS written,
                           count(*) FILTER (WHERE p.catalog_slug IS NOT NULL AND p.catalog_base -> 'definition' IS DISTINCT FROM v.definition) AS different,
                           count(*) FILTER (WHERE p.catalog_slug IS NOT NULL AND p.catalog_base -> 'definition' IS NOT DISTINCT FROM v.definition) AS same
                    FROM public.practice p LEFT JOIN public.practice_version v ON v.id = p.current_version_id
                    WHERE p.kind = ANY (string_to_array(?, ','))
                    """)) {
            statement.setString(1, kinds);
            try (var counts = statement.executeQuery()) {
                counts.next();
                long written = counts.getLong("written");
                long different = counts.getLong("different");
                long same = counts.getLong("same");
                long total = written + different + same;
                if (total > 0) {
                    log.warn(
                            "The upgrade deletes the practices that review only repositories or files: {}."
                                    + " Written by an admin: {}. From the catalog and different from it: {}."
                                    + " From the catalog and the same: {}.",
                            total,
                            written,
                            different,
                            same);
                }
            }
        } catch (SQLException failure) {
            throw new CustomChangeException("Could not count the repository and file practices.", failure);
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Counted the repository and file practices.";
    }

    @Override
    public void setUp() {}

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {}

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors().checkRequiredField("kinds", kinds);
    }
}
