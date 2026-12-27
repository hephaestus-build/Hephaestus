package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingErasure;
import de.tum.cit.aet.hephaestus.delivery.adapter.ActionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

@Tag("database")
class ThreadMessageMigrationTest {
    private static final String CHANGELOG = "-feat-threads-are-messages.xml";
    private static final String EXPECTED = """
            SELECT (to_jsonb(a) || jsonb_build_object('kind',
                CASE WHEN kind='RESOLVE_FEEDBACK_THREAD' THEN 'WORK_THREAD' ELSE kind END))::text
            FROM agent_action a ORDER BY id
            """;
    private static final String TRIGGER = "SELECT tgenabled FROM pg_trigger WHERE tgname='agent_action_lifecycle'";

    @Test
    void shouldKeepActionsAndFinishAnErasureFrozenBeforeTheUpgrade() throws Exception {
        var database = before();
        PracticeMigrationFixture.execute(database, file("wanted-and-seen.seed.sql"));
        PracticeMigrationFixture.execute(database, file("comment-placements.seed.sql"));
        PracticeMigrationFixture.execute(database, """
                INSERT INTO account(id,display_name) VALUES (984125,'Writer');
                INSERT INTO identity_provider(id,type,server_url) VALUES (984125,'GITHUB','https://tool.example');
                INSERT INTO identity(account_id,provider_id,provider_user_key,linked_via) VALUES (984125,984125,'42','MANUAL');
                """);
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var mapper = new ObjectMapper();
        var scope = new PersonScope(984125L, List.of(), List.of());
        var old = new JdbcPersonDataStore(
                jdbc,
                mapper,
                "feedback_thread_resolution_actor",
                "feedback_thread_resolution",
                "t.workspace_id=984100 AND t.actor='42'",
                "id,workspace_id,item_id,thread_ref,actor,provider",
                "id,workspace_id",
                "actor=NULL",
                -216);
        var frozen = old.select(scope);
        var before = PersonDataBundles.records(old, frozen, scope);
        assertThat(before).hasSize(1);
        var actions = PracticeMigrationFixture.column(database, EXPECTED);

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT to_jsonb(a)::text FROM agent_action a ORDER BY id"))
                .isEqualTo(actions);
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT count(*) FROM agent_action WHERE kind='WORK_THREAD'"))
                .containsExactly("11");
        assertThat(PracticeMigrationFixture.column(database, TRIGGER)).containsExactly("O");
        PracticeMigrationFixture.execute(database, file("comment-placements.expect.sql"));
        var actor = new ActionPersonDataCatalog(jdbc, mapper)
                .contributors().stream()
                        .filter(store -> store.store().equals(old.store()))
                        .findFirst()
                        .orElseThrow();
        assertThat(PersonDataBundles.records(actor, frozen, scope)).isEqualTo(before);
        assertThat(((StillMatchingErasure) actor).eraseStillMatching(frozen, scope))
                .isOne();
        assertThat(
                        PracticeMigrationFixture.column(
                                database,
                                "SELECT actor FROM thread_message WHERE workspace_id=984100 AND actor IS NOT NULL ORDER BY generation"))
                .containsExactly("53", "64", "75");

        // Delete as the application, then check outside its row policies so they cannot hide an orphan.
        assertThat(PracticeMigrationFixture.column(PostgreSQLTestContainer.asApplication(database), """
                DELETE FROM feedback_thread_resolution WHERE workspace_id=984100 AND thread_ref='thread-5'
                RETURNING id::text
                """))
                .containsExactly("00000000-0000-0000-0000-000000984125");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT generation FROM thread_message WHERE workspace_id=984100 ORDER BY generation
                """)).containsExactly("1", "2", "3", "4", "6", "7", "8");

        assertThat(PracticeMigrationFixture.column(PostgreSQLTestContainer.asApplication(database), """
                DELETE FROM feedback_copy WHERE workspace_id=984100 AND id='00000000-0000-0000-0000-000000984111'
                RETURNING id::text
                """))
                .containsExactly("00000000-0000-0000-0000-000000984111");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT generation FROM thread_message WHERE workspace_id=984100 ORDER BY generation
                """)).containsExactly("2", "3", "4", "6", "7", "8");
    }

    @Test
    void shouldStopIfAnActionDoesNotMove() throws Exception {
        var database = before();
        PracticeMigrationFixture.execute(database, file("wanted-and-seen.seed.sql"));
        PracticeMigrationFixture.execute(database, """
                CREATE FUNCTION skip_thread() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RETURN NULL; END $$;
                CREATE TRIGGER skip_thread BEFORE UPDATE ON agent_action FOR EACH ROW
                WHEN (NEW.kind='WORK_THREAD') EXECUTE FUNCTION skip_thread();
                """);
        assertThatThrownBy(() -> upgrade(database))
                .rootCause()
                .hasMessageStartingWith("ERROR: The number of thread actions changed during the conversion.");
        assertThat(PracticeMigrationFixture.column(database, TRIGGER)).containsExactly("O");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT count(*) FROM agent_action WHERE kind='RESOLVE_FEEDBACK_THREAD'"))
                .containsExactly("11");
    }

    private static TestDatabase before() throws Exception {
        String name = "thread_message_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        PracticeMigrationFixture.upgradeBefore(PostgreSQLTestContainer.asOwner(database), "prod", CHANGELOG);
        return database;
    }

    private static void upgrade(TestDatabase administrator) throws Exception {
        var database = PostgreSQLTestContainer.asOwner(administrator);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String file(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                ThreadMessageMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
