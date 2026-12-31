package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Objects;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lists each shipped package of the engine before the runtime with its successor in this release, for the statements
 * that move the unchanged copies of shipped packages and practices.
 */
public final class ConvertedWorkflowsChange implements CustomTaskChange {
    /** The digest of the earlier default package. It is no practice package, so {@link ShippedPractices} does not list it. */
    private static final String EARLIER_DEFAULT = "75d7d0f9fadb1fcb8e98f05f12d4528cfe132d199c18a136e2a4d6fe839e9535";

    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Converted workflows require a JDBC database");
        var json = JsonMapper.builder().build();
        try (var insert = connection
                .getUnderlyingConnection()
                .prepareStatement("INSERT INTO public.converted_workflow"
                        + " (slug, before_digest, before, digest, files, runtime_package)"
                        + " VALUES (?, ?, ?::jsonb, ?, ?::jsonb, ?::jsonb)")) {
            var packages = new HashMap<String, String>();
            for (var item : json.readTree(ShippedWorkflows.RELEASE))
                packages.put(
                        item.required("workflow").asString(),
                        item.required("runtimePackage").toString());
            var successors = ShippedWorkflows.bundled();
            for (var stored : ShippedPractices.workflows().entrySet()) {
                String slug = stored.getKey();
                var files = Objects.requireNonNull(successors.get(slug), "The release has no successor of " + slug);
                insert.setString(1, slug);
                insert.setString(2, new FolderWorkflow(slug, slug, stored.getValue()).digest());
                insert.setString(3, json.writeValueAsString(stored.getValue()));
                insert.setString(4, new FolderWorkflow(slug, slug, files).digest());
                insert.setString(5, json.writeValueAsString(files));
                insert.setString(
                        6, Objects.requireNonNull(packages.get(slug), "The release has no package of " + slug));
                insert.addBatch();
            }
            var standard = ShippedWorkflows.standard();
            insert.setString(1, "default");
            insert.setString(2, EARLIER_DEFAULT);
            insert.setString(3, null);
            insert.setString(4, standard.digest());
            insert.setString(5, json.writeValueAsString(standard.files()));
            insert.setString(6, Objects.requireNonNull(packages.get("default"), "The release has no default package"));
            insert.addBatch();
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
