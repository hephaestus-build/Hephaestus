package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.tum.cit.aet.hephaestus.accounts.privacy.AccountOwnerScope;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionPersonStores;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.ExampleNotes;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookTables;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("database")
class NotebookDatabaseTest {
    @Test
    void enforcesWorkspaceAndConnectionForPageCountAndItem() throws Exception {
        var postgres = TestDatabaseCleanup.createDatabase("notebook_access");
        var application = PostgreSQLTestContainer.asApplication(postgres);
        try (var owner = DriverManager.getConnection(postgres.jdbcUrl(), postgres.username(), postgres.password());
                var ddl = owner.createStatement()) {
            ddl.execute("""
                        CREATE FUNCTION public.current_owner_workspace() RETURNS bigint LANGUAGE sql STABLE
                        AS $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint $$;
                        CREATE FUNCTION public.current_owner_account() RETURNS bigint LANGUAGE sql STABLE
                        AS $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_account', true), '')::bigint $$;
                        CREATE FUNCTION public.current_owner_board() RETURNS bigint LANGUAGE sql STABLE AS $$ SELECT NULL::bigint $$;
                        CREATE TABLE public.integration_server(id bigint, type text);
                        INSERT INTO public.integration_server VALUES (7,'NOTEBOOK');
                        CREATE VIEW public.integration_server_view WITH (security_invoker=true) AS
                            SELECT id, type FROM public.integration_server;
                        GRANT SELECT ON public.integration_server, public.integration_server_view TO hephaestus_app;
                        CREATE FUNCTION public.tool_person_subjects(tool text)
                        RETURNS TABLE(workspace_id bigint, connection_id bigint, server_id bigint, subject text, team_id text)
                        LANGUAGE sql STABLE AS $$
                            SELECT 1::bigint,1::bigint,7::bigint,'mine'::text,'team'::text WHERE tool='NOTEBOOK'
                        $$;
                        CREATE SCHEMA notebook;
                        CREATE TABLE public.connection(workspace_id bigint, id bigint, PRIMARY KEY(workspace_id, id));
                        INSERT INTO public.connection VALUES (1,1),(1,2),(2,3);
                        CREATE TABLE public.active_reader(
                            workspace_id bigint NOT NULL, connection_id bigint NOT NULL,
                            account_id bigint, subject text, active boolean,
                            FOREIGN KEY(workspace_id, connection_id) REFERENCES public.connection(workspace_id, id));
                        INSERT INTO public.active_reader VALUES (1,1,1,'mine',true),(1,2,1,'mine',true);
                        ALTER TABLE public.active_reader ENABLE ROW LEVEL SECURITY;
                        ALTER TABLE public.active_reader FORCE ROW LEVEL SECURITY;
                        CREATE POLICY reader_owner ON public.active_reader TO hephaestus_app
                            USING (workspace_id=public.current_owner_workspace());
                        GRANT SELECT ON public.active_reader TO hephaestus_app;
                        CREATE TABLE notebook.note (
                            workspace_id bigint NOT NULL, note_id text NOT NULL, author_subject text,
                            body text, events jsonb, published boolean NOT NULL, revision text DEFAULT 'v1',
                            id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                            connection_id bigint NOT NULL, UNIQUE (workspace_id, connection_id, note_id),
                            FOREIGN KEY(workspace_id, connection_id) REFERENCES public.connection(workspace_id, id));
                        ALTER TABLE notebook.note ENABLE ROW LEVEL SECURITY;
                        ALTER TABLE notebook.note FORCE ROW LEVEL SECURITY;
                        CREATE POLICY note_owner ON notebook.note TO hephaestus_app
                            USING (workspace_id = public.current_owner_workspace())
                            WITH CHECK (workspace_id = public.current_owner_workspace());
                        CREATE POLICY note_person ON notebook.note FOR SELECT TO hephaestus_app
                            USING (workspace_id=1 AND connection_id=1 AND public.current_owner_account()=1
                               AND author_subject=NULLIF(current_setting('hephaestus.owner_person',true),'')::jsonb
                                   #>> '{identities,0,subject}');
                        GRANT USAGE ON SCHEMA notebook TO hephaestus_app;
                        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA notebook TO hephaestus_app;
                        GRANT USAGE ON ALL SEQUENCES IN SCHEMA notebook TO hephaestus_app;
                        INSERT INTO notebook.note(workspace_id,connection_id,note_id,author_subject,body,published) VALUES
                            (1,1,'1','other','hidden',true), (1,1,'2','mine','draft',false),
                            (1,1,'3','mine','visible',true), (2,3,'4','mine','foreign',true),
                            (1,2,'3','mine','different',true), (1,2,'6','mine','private',true);
                        UPDATE notebook.note SET events='{"review-a":"accepted","review-b":"changes requested"}'
                        WHERE workspace_id=1 AND connection_id=1 AND note_id='3';
                        """);
        }
        try (var app = DriverManager.getConnection(
                        application.jdbcUrl(), application.username(), application.password());
                var sql = app.createStatement()) {
            assertEquals(0, number(app, """
                        SELECT count(*) FROM pg_roles r
                        WHERE pg_has_role(current_user,r.oid,'SET') AND (r.rolsuper OR r.rolbypassrls OR EXISTS (
                          SELECT FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                          WHERE n.nspname='notebook' AND c.relowner=r.oid))
                        """));
            assertEquals(0, number(app, "SELECT count(*) FROM notebook.note"));
            sql.execute("SET hephaestus.owner_workspace = '1'");
            assertEquals(5, number(app, "SELECT count(*) FROM notebook.note"));
            var wrongPair = assertThrows(SQLException.class, () -> sql.executeUpdate("""
                        INSERT INTO notebook.note(workspace_id, connection_id, note_id, published)
                        VALUES (1, 3, 'bad', true)
                        """));
            assertEquals("23503", wrongPair.getSQLState());
            assertEquals(0, sql.executeUpdate("DELETE FROM notebook.note WHERE note_id='4'"));
            var refused = assertThrows(
                    SQLException.class,
                    () -> sql.executeUpdate(
                            "INSERT INTO notebook.note(workspace_id,connection_id,note_id,author_subject,body,published) VALUES (2,3,'5','mine','bad',true)"));
            assertEquals("42501", refused.getSQLState());
            var dataSource = new SingleConnectionDataSource(app, true);
            var named = new NamedParameterJdbcTemplate(dataSource);
            var tables = new NotebookTables(new IntegrationRows(
                    named,
                    new ConnectionPersonStores(named, new ObjectMapper()),
                    new AccountOwnerScope(new JdbcTemplate(dataSource)),
                    new TransactionTemplate(new DataSourceTransactionManager(dataSource))));
            assertEquals(
                    Set.of("notebook.note.author_subject", "notebook.note.body", "notebook.note.events"),
                    tables.tables().getFirst().erasedColumns());
            assertEquals(1, tables.contributors().size());
            var grants = new ItemReads.Grants() {
                private boolean denyLive;

                @Override
                public AccessRule.Reader check(AccessRule.Request request) {
                    return new AccessRule.Reader(
                            1, 1, 1, "https://notebook.example", new ConnectionVersion(1, 1), Set.of("mine"));
                }

                @Override
                public Optional<Set<String>> liveRestriction(AccessRule.Reader reader, AccessRule.Request request) {
                    return denyLive ? Optional.of(Set.of()) : Optional.empty();
                }
            };
            var reads = new ItemReads<>(grants, ExampleNotes.rule(dataSource), ExampleNotes.source(dataSource));
            var request = new AccessRule.Request("read", Set.of("body"));
            assertEquals(1, reads.count(request));
            assertEquals(List.of("visible"), reads.list(request, 0, 1));
            assertTrue(reads.get(request, "1").isEmpty());
            assertTrue(reads.get(request, "4").isEmpty());
            assertTrue(reads.get(request, "6").isEmpty());
            assertEquals(Optional.of("visible"), reads.get(request, "3"));
            var first = new ItemReads.Snapshot("3", "v1", Optional.of("review-a"));
            var second = new ItemReads.Snapshot("3", "v1", Optional.of("review-b"));
            assertEquals(Optional.of("accepted"), reads.evidence(request, first));
            assertEquals(Optional.of("changes requested"), reads.evidence(request, second));
            assertEquals(
                    Optional.of("visible"),
                    reads.evidence(request, new ItemReads.Snapshot("3", "v1", Optional.empty())));
            assertTrue(reads.evidence(request, new ItemReads.Snapshot("3", "v1", Optional.of("unknown")))
                    .isEmpty());
            assertTrue(reads.evidence(request, new ItemReads.Snapshot("3", "other", first.eventId()))
                    .isEmpty());
            grants.denyLive = true;
            assertEquals(0, reads.count(request));
            assertTrue(reads.list(request, 0, 10).isEmpty());
            assertTrue(reads.get(request, "3").isEmpty());
            assertTrue(reads.evidence(request, first).isEmpty());
            grants.denyLive = false;
            try (var owner = DriverManager.getConnection(postgres.jdbcUrl(), postgres.username(), postgres.password());
                    var revoke = owner.createStatement()) {
                revoke.executeUpdate("UPDATE public.active_reader SET active=false WHERE connection_id=1");
            }
            assertEquals(0, reads.count(request));
            assertTrue(reads.list(request, 0, 10).isEmpty());
            assertTrue(reads.get(request, "3").isEmpty());

            assertTrue(reads.evidence(request, second).isEmpty());
            var store = assertInstanceOf(
                    PersonDataCatalog.Store.class, tables.contributors().getFirst());
            var scope = new PersonScope(1L, List.of(new PersonIdentity(7, "mine", "team")), List.of());
            assertTrue(store.select(scope).rows().isEmpty());
            sql.execute("SET hephaestus.owner_account = '1'");
            var selection = store.select(scope);
            assertEquals(2, selection.rows().size());
            assertEquals(
                    List.of("draft", "visible"),
                    store.export(selection, scope).stream()
                            .map(row -> row.path("body").asString())
                            .sorted()
                            .toList());
            sql.execute("RESET hephaestus.owner_workspace");
            sql.execute("RESET hephaestus.owner_account");
            assertThrows(
                    PersonDataSelectionIncomplete.class,
                    () -> store.prepareErasure(new PersonDataSelection(List.of()), scope));
            store.prepareErasure(selection, scope);
            assertEquals(0, number(app, "SELECT count(*) FROM notebook.note"));
            sql.execute("SET hephaestus.owner_workspace = '1'");
            sql.execute("SET hephaestus.owner_account = '1'");
            assertEquals(2, store.erase(selection, scope));
            assertEquals(0, store.erase(selection, scope));
            assertEquals(0, number(app, """
                        SELECT count(*) FROM notebook.note n WHERE connection_id=1 AND to_jsonb(n)::text ~ 'mine|draft|visible|accepted|changes requested'
                        """));
            assertEquals(1, number(app, "SELECT count(*) FROM notebook.note WHERE body='hidden'"));
            assertEquals(
                    2,
                    number(app, "SELECT count(*) FROM notebook.note WHERE connection_id=2 AND author_subject='mine'"));
            sql.execute("SET hephaestus.owner_workspace = '2'");
            assertEquals(1, number(app, "SELECT count(*) FROM notebook.note WHERE body='foreign'"));
        }
    }

    private static long number(Connection app, String query) throws SQLException {
        try (var statement = app.createStatement();
                var rows = statement.executeQuery(query)) {
            assertTrue(rows.next());
            return rows.getLong(1);
        }
    }
}
