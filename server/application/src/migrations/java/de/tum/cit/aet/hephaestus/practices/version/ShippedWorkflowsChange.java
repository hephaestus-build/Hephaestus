package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import java.sql.SQLException;
import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.CustomPreconditionErrorException;
import liquibase.exception.CustomPreconditionFailedException;
import liquibase.exception.ValidationErrors;
import liquibase.precondition.CustomPrecondition;
import liquibase.resource.ResourceAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lists the workflow packages of this release for the statement that converts practice scripts. As a precondition of its
 * file, it runs before the first pending change of an upgrade and halts it if a practice in use cannot be read.
 */
public final class ShippedWorkflowsChange implements CustomTaskChange, CustomPrecondition {
    private static final Logger log = LoggerFactory.getLogger(ShippedWorkflowsChange.class);

    /** Each release since the 1.0.0 baseline stores these keys. After the conversion, a later release can store others. */
    private static final String DAMAGED = """
            SELECT p.workspace_id, coalesce(nullif(btrim(v.definition->>'name'), ''), p.slug)
            FROM public.practice p
            LEFT JOIN public.practice_version v ON v.workspace_id = p.workspace_id AND v.practice_id = p.id
                AND v.id = p.current_version_id
            WHERE NOT EXISTS (SELECT FROM public.databasechangelog WHERE id = '1798390800000-1' AND author = 'hephaestus')
              AND (v.id IS NULL
               OR coalesce(btrim(v.definition->>'name'), '') = '' OR coalesce(btrim(v.definition->>'criteria'), '') = ''
               OR coalesce(jsonb_typeof(v.definition->'script'), '') NOT IN ('string', 'null')
               OR EXISTS (SELECT FROM unnest(ARRAY['reviewOn', 'reads', 'reviewedBy', 'guidance']) AS part(name)
                    WHERE jsonb_typeof(v.definition->part.name) IS DISTINCT FROM 'object'))
            ORDER BY p.workspace_id, p.id
            """;

    @Override
    public void check(Database database) throws CustomPreconditionErrorException, CustomPreconditionFailedException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomPreconditionErrorException("The check of the stored practices requires a JDBC database");
        try (var statement = connection.getUnderlyingConnection().createStatement()) {
            // A new database has no practice.
            try (var table = statement.executeQuery("SELECT to_regclass('public.practice_version') IS NOT NULL")) {
                if (!table.next() || !table.getBoolean(1)) return;
            }
            boolean damaged = false;
            try (var rows = statement.executeQuery(DAMAGED)) {
                while (rows.next()) {
                    damaged = true;
                    log.error(
                            "The stored text of the practice \"{}\" in workspace {} is damaged. Keep the current release and report this line to the maintainers.",
                            rows.getString(2),
                            rows.getLong(1));
                }
            }
            if (damaged)
                throw new CustomPreconditionFailedException(
                        "The upgrade stopped, because the stored text of a practice is damaged. The log names each one.");
        } catch (SQLException exception) {
            throw new CustomPreconditionErrorException("The stored practices could not be read", exception);
        }
    }

    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Shipped workflows require a JDBC database");
        var json = JsonMapper.builder().build();
        // A pending conversion uses the files of the release that runs it, including TypeScript-only packages.
        try (var statement = connection.getUnderlyingConnection().createStatement()) {
            statement.execute("""
                    ALTER TABLE public.workflow_version DROP CONSTRAINT ck_workflow_version_files,
                        ADD CONSTRAINT ck_workflow_version_files CHECK (jsonb_typeof(files) = 'object'
                            AND jsonb_exists(files, 'workflow.ts') AND octet_length(files::text) <= 1589248)
                    """);
        } catch (SQLException exception) {
            throw new CustomChangeException("The shipped workflow files could not be prepared", exception);
        }
        try (var insert = connection
                .getUnderlyingConnection()
                .prepareStatement(
                        "INSERT INTO public.shipped_workflow (slug, digest, files) VALUES (?, ?, ?::jsonb)")) {
            var packages = ShippedPractices.workflows();
            for (var folder : ShippedPractices.folders().keySet()) {
                String slug = folder.substring(folder.indexOf('/') + 1);
                // The conversion stops a practice that has no package here. A practice that now uses the default
                // workflow gets a package with an old manifest, and the change that removes those packages follows.
                var files = packages.getOrDefault(slug, Map.of("workflow.ts", "", "workflow.json", "{}"));
                insert.setString(1, slug);
                insert.setString(2, new FolderWorkflow(slug, slug, files).digest());
                insert.setString(3, json.writeValueAsString(files));
                insert.addBatch();
            }
            insert.executeBatch();
        } catch (SQLException exception) {
            throw new CustomChangeException("The shipped workflows could not be listed", exception);
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Listed the workflows of this release";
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
