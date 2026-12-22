package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A suspended connection stops the upgrade before its first change set, because only a person can resume or disconnect
 * it. The database stays as it was, so the previous release can start again. Without one, the upgrade completes and the
 * database refuses a new suspended connection. A request for a first connection then needs no connection.
 */
@Tag("database")
class ConnectionSuspendRemovalMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-connection-suspend.xml";
    /** An earlier changelog of the same release. It renames saved deliveries, so the stored rows show if it ran. */
    private static final String FIRST_CHANGELOG = "-move-connections-folders.xml";
    /** The query in {@code .migration/connection-suspend-removed.md} and in the message of the stop. */
    private static final String GUIDE_QUERY = "SELECT c.id, w.slug, c.kind FROM connection c"
            + " JOIN workspace w ON w.id = c.workspace_id WHERE c.state = 'SUSPENDED'";

    private static final String REMOVED_LISTENER =
            "de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabConnectionStateListener.onDeactivated("
                    + "de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent$Deactivated)";

    private static final String KEPT_LISTENER =
            "de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceRemovalDispatcher.on("
                    + "de.tum.cit.aet.hephaestus.connections.connection.ConnectionCredentialsReplacedEvent)";

    /** The listener under the name that it had when this changelog ran. A later one gives today's name. */
    private static String beforeFinalNames(String listener) {
        return listener.replace("connections.connection.Connection", "connections.api.Connection")
                .replace("connections.removal.ProviderResourceRemoval", "connections.repair.ProviderResourceRepair");
    }

    /** The listener under the name that the previous release stored. */
    private static String beforeRename(String listener) {
        return beforeFinalNames(listener)
                .replace("connections.api.", "connections.events.")
                .replace("connections.repair.", "connections.connection.repair.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldStopOnASuspendedConnectionAndRefuseANewOneOnceAPersonDecided(String context) throws Exception {
        String name = "connection_suspend_" + context;
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, context, FIRST_CHANGELOG);
        PracticeMigrationFixture.execute(
                owner, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status) VALUES
                  (979901,'suspend-a','A','suspend-a','ORG','ACTIVE'),
                  (979902,'suspend-b','B','suspend-b','ORG','ACTIVE');
                INSERT INTO connection(id,workspace_id,kind,instance_key,state,config) VALUES
                  (979911,979901,'GITHUB','a','ACTIVE','{"type":"GITHUB_PAT"}'),
                  (979912,979901,'SLACK','b','SUSPENDED','{"type":"SLACK","teamId":"b"}'),
                  (979913,979902,'OUTLINE','c','SUSPENDED','{"type":"OUTLINE"}'),
                  (979914,979902,'GITHUB','d','PENDING','{"type":"GITHUB_PAT"}'),
                  (979915,979902,'SLACK','e','UNINSTALLED','{"type":"SLACK","teamId":"e"}');
                INSERT INTO connection_audit(connection_id,workspace_id,event_type,from_state,to_state,actor_kind)
                  VALUES (979912,979901,'SUSPEND','ACTIVE','SUSPENDED','ADMIN');
                INSERT INTO event_publication(id,listener_id,event_type,serialized_event,publication_date) VALUES
                  ('00000000-0000-0000-0000-000000979921','%s','event','{}',now()),
                  ('00000000-0000-0000-0000-000000979922','%s','event','{}',now());
                """.formatted(beforeRename(REMOVED_LISTENER), beforeRename(KEPT_LISTENER)));
        var before = stored(owner);

        try (var liquibase = liquibase(owner)) {
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, context, FIRST_CHANGELOG))
                    .hasStackTraceContaining("because a suspended connection exists")
                    .hasStackTraceContaining(GUIDE_QUERY)
                    .hasStackTraceContaining("Start the previous release again. Resume or disconnect each one there");
        }
        assertThat(stored(owner)).as("the stopped upgrade changed nothing").isEqualTo(before);
        assertThat(PracticeMigrationFixture.column(owner, GUIDE_QUERY + " ORDER BY 1"))
                .containsExactly("979912", "979913");

        // What the running release writes when a person resumes one connection and disconnects the other.
        PracticeMigrationFixture.execute(owner, "UPDATE connection SET state = 'ACTIVE' WHERE id = 979912");
        PracticeMigrationFixture.execute(owner, "UPDATE connection SET state = 'UNINSTALLED' WHERE id = 979913");

        PracticeMigrationFixture.upgradeBefore(owner, context, CHANGELOG);

        // A stopped process can commit a change set before Liquibase records it, so a second run must also pass.
        for (int run = 1; run <= 2; run++) {
            try (var liquibase = liquibase(owner)) {
                PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            }
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT state FROM connection WHERE id BETWEEN 979911 AND 979915 ORDER BY id"))
                    .containsExactly("ACTIVE", "ACTIVE", "UNINSTALLED", "PENDING", "UNINSTALLED");
            assertThat(PracticeMigrationFixture.column(owner, CHECK_IS_VALID)).containsExactly("t");
            assertThatThrownBy(() -> suspend(owner)).hasStackTraceContaining("ck_connection_state");
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT to_state FROM connection_audit WHERE connection_id = 979912"))
                    .as("the history keeps the old state")
                    .containsExactly("SUSPENDED");
            assertThat(PracticeMigrationFixture.column(owner, "SELECT listener_id FROM event_publication"))
                    .containsExactly(beforeFinalNames(KEPT_LISTENER));
            if (run == 1) {
                PracticeMigrationFixture.execute(
                        owner, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
            }
        }

        request(owner, "reconnect", "979911");
        request(owner, "first", "NULL");
        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, "SELECT nonce FROM oauth_state_nonce"))
                .as("the previous release needs a connection in each request")
                .containsExactly("reconnect");
        assertThatThrownBy(() -> request(owner, "later", "NULL")).hasStackTraceContaining("connection_id");
        assertThat(PracticeMigrationFixture.column(owner, CHECK_IS_VALID)).containsExactly("t");
        suspend(owner);
        assertThat(PracticeMigrationFixture.column(owner, GUIDE_QUERY)).containsExactly("979911");
    }

    private static final String CHECK_IS_VALID =
            "SELECT convalidated FROM pg_constraint WHERE conname = 'ck_connection_state'";

    private static void request(TestDatabase owner, String nonce, String connectionId) {
        PracticeMigrationFixture.execute(
                owner,
                "INSERT INTO oauth_state_nonce(nonce,workspace_id,kind,issued_at,connection_id,lifecycle_generation)"
                        + " VALUES ('" + nonce + "',979901,'GITHUB',now()," + connectionId + ",0)");
    }

    private static void suspend(TestDatabase owner) {
        PracticeMigrationFixture.execute(owner, "UPDATE connection SET state = 'SUSPENDED' WHERE id = 979911");
    }

    /** What the upgrade writes in these tables: the check, the connections, the deliveries and the history of changes. */
    private static List<String> stored(TestDatabase owner) {
        return PracticeMigrationFixture.column(owner, """
                SELECT 'check ' || pg_get_constraintdef(oid) || convalidated
                  FROM pg_constraint WHERE conname = 'ck_connection_state'
                UNION ALL SELECT 'connection ' || to_jsonb(c)::text FROM connection c
                UNION ALL SELECT 'delivery ' || id || listener_id FROM event_publication
                UNION ALL SELECT 'changesets ' || count(*) FROM databasechangelog
                ORDER BY 1
                """).stream()
                .map(String::valueOf)
                .toList();
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
