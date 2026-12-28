package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ReviewEngineBuildMigrationTest {
    private static final String CHANGELOG = "-feat-review-engine-build.xml";
    private static final String CONTEXT = "prod";
    private static final String BUILDS = """
            SELECT item_id || ' ' || coalesce(engine_build, 'none') FROM review
            WHERE workspace_id = 985002 ORDER BY item_id
            """;
    private static final String METHOD = "SELECT method::text FROM review_practice WHERE workspace_id = 985002";
    private static final String CHECK = """
            SELECT convalidated::text || ' ' || pg_get_constraintdef(oid) FROM pg_constraint
            WHERE conrelid = 'review_practice'::regclass AND conname = 'ck_review_practice_method'
            """;

    @Test
    void shouldMarkOnlyReviewsWithOpenWorkAndTakeTheBuildOutOfTheMethodOnRollback() throws Exception {
        String name = "engine_build_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        // Production migrates as the owner. Only the rows of this test need the administrator.
        var owner = PostgreSQLTestContainer.asOwner(database);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT (rolsuper OR rolbypassrls)::text FROM pg_roles WHERE rolname = current_user"))
                .as("row security holds for the role that migrates")
                .containsExactly("false");
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        // Item 1 has an open review, item 2 a finished review with an open job, and item 3 a finished review without
        // one.
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,stop_reason,
                                   ordered_at,completed_at,version_kind,audience)
                SELECT ('00000000-0000-0000-0000-00000098502' || item)::uuid,985002,item,'scm.pull_request','ITEM','v1',
                       'REQUEST',status,reason,now(),CASE WHEN reason IS NOT NULL THEN now() END,'ITEM_REVISION','PERSONAL'
                FROM (VALUES (1,'QUEUED',NULL),(2,'PARTIAL','EXECUTION_INCOMPLETE'),(3,'PARTIAL','EXECUTION_INCOMPLETE'))
                    AS r(item,status,reason);
                INSERT INTO review_job(id,review_id,workspace_id,submitted_at,trace_id,input,config_snapshot,run_id)
                VALUES (gen_random_uuid(),'00000000-0000-0000-0000-000000985022',985002,now(),repeat('f',32),'{}','{}',gen_random_uuid());
                INSERT INTO review_practice(review_id,workspace_id,practice_id,status,reason,level,method)
                VALUES ('00000000-0000-0000-0000-000000985023',985002,1,'WITHHELD','EXECUTION_INCOMPLETE','ITEM',
                        jsonb_build_object('epoch',1,'models','[]'::jsonb,'modelDigest',review_model_digest('[]'::jsonb)));
                SET session_replication_role = DEFAULT;
                """);
        assertThat(PracticeMigrationFixture.column(database, "SELECT status FROM review_job"))
                .as("the job is open")
                .containsExactly("QUEUED");
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            String earlierCheck = Objects.requireNonNull(
                            PracticeMigrationFixture.column(database, CHECK).getFirst())
                    .replaceFirst("^true ", "");
            var earlierMethod = PracticeMigrationFixture.column(database, METHOD);

            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, BUILDS))
                    .containsExactly("1 before-steps", "2 before-steps", "3 none");
            assertThat(PracticeMigrationFixture.column(database, METHOD)).isEqualTo(earlierMethod);
            assertThat(PracticeMigrationFixture.column(database, CHECK))
                    .singleElement()
                    .asString()
                    .startsWith("true ")
                    .contains("engineBuild");

            PracticeMigrationFixture.execute(database, """
                    SET session_replication_role = replica;
                    UPDATE review_practice SET method = method || jsonb_build_object('engineBuild',repeat('a',64))
                    WHERE workspace_id = 985002;
                    SET session_replication_role = DEFAULT;
                    """);
            assertThat(PracticeMigrationFixture.column(database, METHOD)).isNotEqualTo(earlierMethod);
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, METHOD)).isEqualTo(earlierMethod);
            assertThat(PracticeMigrationFixture.column(database, CHECK))
                    .singleElement()
                    .asString()
                    .startsWith("true ")
                    .doesNotContain("engineBuild");
            // The rollback words the check in another way. So the earlier check itself reads the stored method here.
            PracticeMigrationFixture.execute(
                    database, "ALTER TABLE review_practice ADD CONSTRAINT ck_earlier_method " + earlierCheck);
        }
    }
}
