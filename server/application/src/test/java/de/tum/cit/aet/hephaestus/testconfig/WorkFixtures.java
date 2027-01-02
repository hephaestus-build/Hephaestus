package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.security.SecretBinding;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.mockito.Mockito;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Select work through the same connection fence and item writer as a provider. */
public final class WorkFixtures {
    private WorkFixtures() {}

    /** Bind the caller before its transaction, or use the connection setup has already opened. */
    public static <T> T inWorkspace(long workspace, Supplier<T> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return WorkspaceTestFixtures.readInWorkspace(
                    WorkspaceTestFixtures.monitorJdbc(), workspace, ignored -> action.get());
        }
        return OrganizationJobs.workspace(workspace).call(action::get);
    }

    public static Optional<Item> item(ItemRepository rows, long workspace, long id) {
        return inWorkspace(workspace, () -> rows.findByIdAndWorkspaceId(id, workspace));
    }

    public static Optional<Item> item(ItemRepository rows, ItemRef ref) {
        return item(rows, ref.workspaceId(), ref.itemId());
    }

    /** A test with more than one connection of the tool must say which one supplies the work. */
    public static long active(long workspaceId, ItemKind kind) {
        String tool = Objects.requireNonNull(kind.sourceTool());
        return writeIn(
                workspaceId,
                jdbc -> jdbc.sql("""
                SELECT id FROM connection WHERE workspace_id=? AND kind=? AND state='ACTIVE'
                """)
                        .params(workspaceId, tool)
                        .query(Long.class)
                        .optional()
                        .orElseGet(() -> {
                            if (tool.equals("SLACK")) return connectSlack(jdbc, workspaceId);
                            String origin = switch (tool) {
                                case "GITHUB" -> "https://github.com";
                                case "GITLAB" -> "https://gitlab.example.test";
                                case "OUTLINE" -> "https://docs.example.test";
                                default -> throw new IllegalArgumentException("Select the connection for " + tool);
                            };
                            return jdbc.sql("""
                    INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin,
                                           gitlab_group_id,provider_team_id)
                    VALUES (?,?,gen_random_uuid()::text,'ACTIVE',
                      jsonb_build_object('mode', CASE WHEN ?='GITHUB' THEN 'GITHUB_PAT' ELSE ? END),?,?,?,?) RETURNING id
                    """)
                                    .params(workspaceId, tool, tool, tool, origin, origin)
                                    .param(
                                            tool.equals("GITLAB")
                                                    ? ThreadLocalRandom.current()
                                                            .nextLong(1, Long.MAX_VALUE)
                                                    : null)
                                    .param(
                                            tool.equals("OUTLINE")
                                                    ? UUID.randomUUID().toString()
                                                    : null)
                                    .query(Long.class)
                                    .single();
                        }));
    }

    public record SlackApp(UUID id, long serverId, String nativeId) {
        public String path() {
            return "/webhooks/slack/" + id;
        }

        public void signWith(SystemSecrets secrets, String key) {
            var sealed = secrets.sealText(key, SecretBinding.of("integration_app.signing_secret", id.toString()));
            var client =
                    secrets.sealText("client-test", SecretBinding.of("integration_app.client_secret", id.toString()));
            int changed =
                    write(jdbc -> jdbc.sql("UPDATE integration_app SET signing_secret=?,client_secret=? WHERE id=?")
                            .params(sealed, client, id)
                            .update());
            if (changed != 1) throw new IllegalStateException("Missing Slack app");
        }
    }

    public static SlackApp slackApp(long workspaceId) {
        return write(jdbc -> slackApp(jdbc, workspaceId));
    }

    /** The server that owns the Slack identity in this workspace's organization. */
    public static long slackServer(long workspaceId) {
        return write(jdbc -> {
            registerSlackServer(jdbc, workspaceId);
            return server(jdbc, workspaceId, "SLACK", "https://slack.com");
        });
    }

    /** The Outline server that owns the identities at this address in the organization of the workspace. */
    public static long outlineServer(long workspaceId, String url) {
        return write(jdbc -> {
            registerServer(jdbc, workspaceId, "OUTLINE", url);
            return server(jdbc, workspaceId, "OUTLINE", url);
        });
    }

    /** The server that an activation registers. It is empty in a unit test and for a workspace that is not stored. */
    public static Optional<Long> registeredServer(long workspaceId, String type, String url) {
        if (!PostgreSQLTestContainer.started()) return Optional.empty();
        return write(jdbc -> {
            registerServer(jdbc, workspaceId, type, url);
            return findServer(jdbc, workspaceId, type, url);
        });
    }

    private static long server(JdbcClient jdbc, long workspaceId, String type, String url) {
        return findServer(jdbc, workspaceId, type, url).orElseThrow();
    }

    private static Optional<Long> findServer(JdbcClient jdbc, long workspaceId, String type, String url) {
        return jdbc.sql("""
                SELECT s.id FROM workspace w JOIN integration_server s ON s.organization_id=w.organization_id
                WHERE w.id=? AND s.type=? AND s.server_url=?
                """).params(workspaceId, type, url).query(Long.class).optional();
    }

    private static void registerSlackServer(JdbcClient jdbc, long workspaceId) {
        registerServer(jdbc, workspaceId, "SLACK", "https://slack.com");
    }

    private static void registerServer(JdbcClient jdbc, long workspaceId, String type, String url) {
        jdbc.sql("""
                INSERT INTO integration_server (organization_id,type,server_url,outline_origin)
                SELECT organization_id,?,?,CASE WHEN ?='OUTLINE' THEN ? END FROM workspace WHERE id=?
                ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING
                """).params(type, url, type, url, workspaceId).update();
    }

    private static SlackApp slackApp(JdbcClient jdbc, long workspaceId) {
        registerSlackServer(jdbc, workspaceId);
        return jdbc.sql("""
                    INSERT INTO integration_app (id, organization_id, workspace_id, server_id, native_app_id,
                                                 signing_secret, client_id, client_secret, scopes, version)
                    SELECT gen_random_uuid(), w.organization_id, w.id, s.id, 'A' || s.id || 'W' || w.id,
                           'sealed', 'test', 'sealed', 'read', 1
                    FROM workspace w JOIN integration_server s ON s.organization_id=w.organization_id
                    WHERE w.id=? AND s.workspace_id IS NULL AND s.type='SLACK' AND s.server_url='https://slack.com'
                    ON CONFLICT ON CONSTRAINT uk_native_app DO UPDATE SET scopes=EXCLUDED.scopes
                    RETURNING id, server_id, native_app_id
                """)
                .param(workspaceId)
                .query((row, index) -> new SlackApp(row.getObject(1, UUID.class), row.getLong(2), row.getString(3)))
                .single();
    }

    /** An active connection, for a test whose module may not name one. */
    public static long connectSlack(long workspaceId) {
        return writeIn(workspaceId, jdbc -> connectSlack(jdbc, workspaceId));
    }

    private static long connectSlack(JdbcClient jdbc, long workspaceId) {
        var app = slackApp(jdbc, workspaceId);
        return jdbc.sql("""
                INSERT INTO connection (workspace_id,kind,credentials_associated_data,state,config,origin,
                                        server_id,app_id,provider_team_id)
                VALUES (?,'SLACK',gen_random_uuid()::text,'ACTIVE','{"mode":"SLACK"}','https://slack.com',?,?,?)
                RETURNING id
                """)
                .params(workspaceId, app.serverId(), app.id(), "T" + workspaceId)
                .query(Long.class)
                .single();
    }

    // Row fixtures run without a Spring context. Erasure tests use the injected ItemImports.
    private static ItemImports selections(JdbcClient jdbc) {
        return new ItemImports(jdbc, Mockito.mock(ItemEventService.class));
    }

    public static ItemRef supply(
            long workspaceId, long connectionId, ItemKind kind, String nativeId, @Nullable Long parentItemId) {
        return writeIn(workspaceId, jdbc -> {
            var owner = source(jdbc, workspaceId, connectionId);
            var version = jdbc.sql("""
                    SELECT lifecycle_generation,credentials_generation FROM connection
                    WHERE workspace_id=? AND id=?
                    """)
                    .params(workspaceId, connectionId)
                    .query((row, index) -> new ConnectionVersion(row.getLong(1), row.getLong(2)))
                    .single();
            return selections(jdbc).supply(owner, version, kind, nativeId, parentItemId);
        });
    }

    public static boolean withdraw(long workspaceId, long connectionId, long itemId) {
        return writeIn(workspaceId, jdbc -> selections(jdbc).withdraw(source(jdbc, workspaceId, connectionId), itemId));
    }

    /** A real sync needs the server before it supplies its first item. */
    public static void registerServer(long workspaceId, long connectionId) {
        writeIn(workspaceId, jdbc -> source(jdbc, workspaceId, connectionId));
    }

    private static WorkspaceConnectionRef source(JdbcClient jdbc, long workspaceId, long connectionId) {
        var tool = jdbc.sql("SELECT kind FROM connection WHERE workspace_id=? AND id=?")
                .params(workspaceId, connectionId)
                .query(String.class)
                .single();
        // Fixtures that persisted a connection directly skipped server registration at activation.
        jdbc.sql("""
                INSERT INTO integration_server(organization_id,type,server_url,outline_origin)
                SELECT w.organization_id,c.kind,coalesce(c.server_url,c.origin),CASE WHEN c.kind='OUTLINE' THEN c.origin END
                FROM connection c JOIN workspace w ON w.id=c.workspace_id
                WHERE c.workspace_id=? AND c.id=? AND c.server_id IS NULL
                ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING
                """).params(workspaceId, connectionId).update();
        jdbc.sql("""
                UPDATE connection c SET server_id=s.id FROM integration_server s,workspace w
                WHERE c.workspace_id=? AND c.id=? AND c.server_id IS NULL AND w.id=c.workspace_id
                    AND s.organization_id=w.organization_id AND s.workspace_id IS NULL
                    AND s.type=c.kind AND s.server_url=coalesce(c.server_url,c.origin)
                """).params(workspaceId, connectionId).update();
        return new WorkspaceConnectionRef(IntegrationKind.fromName(tool), workspaceId, null, connectionId);
    }

    /** The rows of an item belong to one workspace, and a test can have another one bound. */
    private static <T> T writeIn(long workspaceId, Function<JdbcClient, T> action) {
        return write(unbound -> {
            var written = new AtomicReference<T>();
            WorkspaceTestFixtures.inWorkspace(
                    WorkspaceTestFixtures.monitorJdbc(),
                    workspaceId,
                    bound -> written.set(action.apply(JdbcClient.create(bound))));
            return written.get();
        });
    }

    private static <T> T write(Function<JdbcClient, T> action) {
        var jdbc = WorkspaceTestFixtures.monitorJdbc();
        if (TransactionSynchronizationManager.isActualTransactionActive()) return action.apply(JdbcClient.create(jdbc));
        var transactions =
                new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        return Objects.requireNonNull(transactions.execute(status -> action.apply(JdbcClient.create(jdbc))));
    }
}
