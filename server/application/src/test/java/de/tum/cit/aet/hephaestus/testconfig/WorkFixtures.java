package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Select work through the same connection fence and item writer as a provider. */
public final class WorkFixtures {
    private WorkFixtures() {}

    /** A test with more than one connection of the tool must say which one supplies the work. */
    public static long active(long workspaceId, ItemKind kind) {
        String tool = Objects.requireNonNull(kind.sourceTool());
        return write(jdbc -> jdbc.sql("""
                SELECT id FROM connection WHERE workspace_id=? AND kind=? AND state='ACTIVE'
                """)
                .params(workspaceId, tool)
                .query(Long.class)
                .optional()
                .orElseGet(() -> {
                    String origin = switch (tool) {
                        case "GITHUB" -> "https://github.com";
                        case "GITLAB" -> "https://gitlab.example.test";
                        case "SLACK" -> "https://slack.com";
                        case "OUTLINE" -> "https://docs.example.test";
                        default -> throw new IllegalArgumentException("Select the connection for " + tool);
                    };
                    return jdbc.sql("""
                    INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin)
                    VALUES (?,?,gen_random_uuid()::text,'ACTIVE',
                      CASE WHEN ?='GITHUB' THEN '{"mode":"GITHUB_PAT"}'::jsonb ELSE '{}'::jsonb END,
                      CASE WHEN ?='SLACK' THEN NULL ELSE ? END,?) RETURNING id
                    """)
                            .params(workspaceId, tool, tool, tool, origin, origin)
                            .query(Long.class)
                            .single();
                }));
    }

    public static ItemRef supply(
            long workspaceId, long connectionId, ItemKind kind, String nativeId, @Nullable Long parentItemId) {
        return write(jdbc -> {
            var owner = source(jdbc, workspaceId, connectionId);
            var version = jdbc.sql("""
                    SELECT lifecycle_generation,credentials_generation FROM connection
                    WHERE workspace_id=? AND id=?
                    """)
                    .params(workspaceId, connectionId)
                    .query((row, index) -> new ConnectionVersion(row.getLong(1), row.getLong(2)))
                    .single();
            return new ItemImports(jdbc).supply(owner, version, kind, nativeId, parentItemId);
        });
    }

    public static boolean withdraw(long workspaceId, long connectionId, long itemId) {
        return write(jdbc -> new ItemImports(jdbc).withdraw(source(jdbc, workspaceId, connectionId), itemId));
    }

    private static WorkspaceConnectionRef source(JdbcClient jdbc, long workspaceId, long connectionId) {
        var tool = jdbc.sql("SELECT kind FROM connection WHERE workspace_id=? AND id=?")
                .params(workspaceId, connectionId)
                .query(String.class)
                .single();
        // Fixtures that persisted a connection directly skipped server registration at activation.
        jdbc.sql("""
                INSERT INTO integration_server(organization_id,type,server_url)
                SELECT w.organization_id,c.kind,coalesce(c.server_url,c.origin)
                FROM connection c JOIN workspace w ON w.id=c.workspace_id
                WHERE c.workspace_id=? AND c.id=? AND c.server_id IS NULL
                ON CONFLICT (organization_id,workspace_id,type,server_url) DO NOTHING
                """).params(workspaceId, connectionId).update();
        jdbc.sql("""
                UPDATE connection c SET server_id=s.id FROM integration_server s,workspace w
                WHERE c.workspace_id=? AND c.id=? AND c.server_id IS NULL AND w.id=c.workspace_id
                    AND s.organization_id=w.organization_id AND s.workspace_id IS NULL
                    AND s.type=c.kind AND s.server_url=coalesce(c.server_url,c.origin)
                """).params(workspaceId, connectionId).update();
        return new WorkspaceConnectionRef(IntegrationKind.fromName(tool), workspaceId, null, connectionId);
    }

    private static <T> T write(Function<JdbcClient, T> action) {
        var jdbc = WorkspaceTestFixtures.monitorJdbc();
        if (TransactionSynchronizationManager.isActualTransactionActive()) return action.apply(JdbcClient.create(jdbc));
        var transactions =
                new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        return Objects.requireNonNull(transactions.execute(status -> action.apply(JdbcClient.create(jdbc))));
    }
}
