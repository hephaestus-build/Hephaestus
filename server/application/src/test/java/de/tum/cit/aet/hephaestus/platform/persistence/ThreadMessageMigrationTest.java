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
        assertThat(PracticeMigrationFixture.column(database, """
                WITH expected(generation,wanted,seen,actor,written,provider,reopens,reason) AS (
                    VALUES (1,NULL,NULL,NULL,false,'GITHUB',true,NULL),
                           (2,true,true,'42',true,'GITHUB',true,NULL),
                           (3,true,true,NULL,true,'GITHUB',true,NULL),
                           (4,false,NULL,NULL,true,'GITHUB',true,NULL),
                           (5,true,NULL,'53',true,'GITHUB',true,'HUMAN_CONTROLLED'),
                           (6,true,NULL,'64',true,'GITLAB',false,'WITHDRAWN'),
                           (7,true,NULL,NULL,false,NULL,NULL,NULL),
                           (8,false,false,'75',false,'GITHUB',true,NULL)),
                actual AS (SELECT m.generation,m.wanted,m.seen,m.actor,m.resolve_written,m.provider,m.reopens,r.stop_reason
                    FROM feedback_thread_resolution r JOIN thread_message m USING (workspace_id,id)
                    WHERE r.workspace_id=984100 AND r.thread_ref='thread-'||m.generation)
                SELECT generation::text FROM (
                    (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)
                    UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
                ) differences
                """)).isEmpty();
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

    @Test
    void shouldCancelQueuedReopensAndKeepTheClosingActionAndItsAddresses() throws Exception {
        String name = "close_thread_" + UUID.randomUUID().toString().replace("-", "");
        String closeOnly = "-refactor-no-reopening-of-threads.xml";
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", closeOnly);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        PracticeMigrationFixture.execute(database, file("comment-placements.seed.sql"));
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_action (id,workspace_id,kind,lane_key,idempotency_key,delivery_key,payload,
                    state,wanted,wanted_revision,seen,max_attempts,next_attempt_at,created_at,updated_at,attempts,
                    lease_epoch,leased_until,write_started_at,restore_barrier_at,restore_outcome,check_after,ended_at,stop_reason)
                SELECT gen_random_uuid(),984100,'WORK_THREAD',label,
                    'feedback-thread:'||id||':'||generation||':'||label||':'||direction,label,
                    CASE WHEN NOT completed THEN jsonb_build_object('resolutionId',id,'generation',generation) END,
                    CASE WHEN completed THEN 'DONE' WHEN leased THEN 'EXECUTING' ELSE 'ADMITTED' END,
                    'PRESENT',1,CASE WHEN completed THEN 'PRESENT' WHEN started THEN 'UNKNOWN' ELSE 'NOTHING' END,
                    8,now(),now(),now(),CASE WHEN leased OR completed THEN 1 ELSE 0 END,
                    CASE WHEN leased OR completed THEN 1 ELSE 0 END,
                    CASE WHEN leased THEN now()+interval '1 minute' END,CASE WHEN started THEN now() END,
                    CASE WHEN pending THEN now() END,CASE WHEN pending THEN 'PENDING' END,
                    CASE WHEN pending THEN now() END,CASE WHEN completed THEN now() END,
                    CASE WHEN completed THEN 'COMPLETED' END
                FROM thread_message
                JOIN (VALUES (4,'waiting','REOPEN',false,false,false,false),
                             (4,'leased','REOPEN',true,false,false,false),
                             (4,'started','REOPEN',true,true,true,false),
                             (7,'resolve','RESOLVE',false,false,false,false),
                             (8,'confirmed','REOPEN',false,true,false,true))
                     AS seed(n,label,direction,leased,started,pending,completed) ON generation=n
                WHERE workspace_id=984100;
                """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", closeOnly);
        }

        PracticeMigrationFixture.execute(database, file("comment-placements.expect.sql"));
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT delivery_key||' '||state||' '||seen||' '||(payload IS NULL)||' '||
                    (leased_until IS NULL)||' '||COALESCE(restore_outcome,'-')||' '||(check_after IS NULL)||' '||
                    (write_started_at IS NOT NULL)
                FROM agent_action WHERE workspace_id=984100 AND kind='WORK_THREAD' ORDER BY delivery_key
                """))
                .containsExactly(
                        "confirmed DONE PRESENT true true - true true",
                        "leased CANCELLED NOTHING true true - true false",
                        "resolve ADMITTED NOTHING false true - true false",
                        "started CANCELLED UNKNOWN true true SUPPRESSED true true",
                        "waiting CANCELLED NOTHING true true - true false");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT stop_reason||' '||resolve_written||' '||(wanted IS NULL)
                FROM feedback_thread_resolution JOIN thread_message USING (workspace_id,id)
                WHERE workspace_id=984100 AND generation=4
                """)).containsExactly("WITHDRAWN true true");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT actor||' '||wanted||' '||seen FROM thread_message WHERE workspace_id=984100 AND generation=8
                """)).containsExactly("75 false false");
    }

    @Test
    void shouldSeedCommentsAfterTheReopenColumnIsGone() throws Exception {
        String closeOnly = "-refactor-no-reopening-of-threads.xml";
        String name = "seed_threads_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", closeOnly);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", closeOnly);
        }
        PracticeMigrationFixture.execute(database, file("comment-placements.seed.sql"));
        PracticeMigrationFixture.execute(database, file("comment-placements.expect.sql"));
    }

    private static TestDatabase before() throws Exception {
        String name = "thread_message_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        PracticeMigrationFixture.upgradeBefore(PostgreSQLTestContainer.asOwner(database), "prod", CHANGELOG);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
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
