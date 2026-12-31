package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import java.sql.SQLException;
import java.util.Objects;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lists each shipped package of the engine before the runtime with its successor in this release, for the statement
 * that moves the unchanged copies of shipped practices.
 */
public final class ConvertedWorkflowsChange implements CustomTaskChange {
    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Converted workflows require a JDBC database");
        var json = JsonMapper.builder().build();
        try (var insert = connection
                .getUnderlyingConnection()
                .prepareStatement("INSERT INTO public.converted_workflow (slug, before, digest, files)"
                        + " VALUES (?, ?::jsonb, ?, ?::jsonb)")) {
            var successors = ShippedWorkflows.bundled();
            for (var stored : ShippedPractices.workflows().entrySet()) {
                String slug = stored.getKey();
                var files = Objects.requireNonNull(successors.get(slug), "The release has no successor of " + slug);
                insert.setString(1, slug);
                insert.setString(2, json.writeValueAsString(stored.getValue()));
                insert.setString(3, new FolderWorkflow(slug, slug, files).digest());
                insert.setString(4, json.writeValueAsString(files));
                insert.addBatch();
            }
            insert.executeBatch();
        } catch (SQLException exception) {
            throw new CustomChangeException("The converted workflows could not be listed", exception);
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Listed the converted workflows of this release";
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
