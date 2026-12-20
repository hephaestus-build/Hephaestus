package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The mentor erasers' lock order changes three owner functions in place and adds an invoker helper. The rollback
 * restores each function's exact definition, owner and grants, and drops the helper; the upgrade then applies again.
 */
@Tag("database")
class MentorEraserLockOrderMigrationTest {
    private static final String CHANGELOG = "-fix-mentor-erasure-lock-order.xml";
    private static final String CONTEXT = "prod";
    private static final String ERASERS = """
            SELECT p.proname || E'\\n' || pg_catalog.pg_get_functiondef(p.oid) || E'\\n'
                || pg_catalog.pg_get_userbyid(p.proowner) || E'\\n' || coalesce(p.proacl::text, '')
            FROM pg_catalog.pg_proc p
            WHERE p.pronamespace = 'public'::regnamespace
              AND p.proname IN ('mentor_erase_member', 'mentor_erase_slack', 'mentor_erase_workspace')
            ORDER BY p.proname
            """;
    private static final String HELPER = """
            SELECT coalesce((SELECT NOT p.prosecdef AND pg_catalog.pg_get_userbyid(p.proowner) = 'hephaestus_owner'
                FROM pg_catalog.pg_proc p WHERE p.oid = to_regprocedure('public.mentor_lock_workspace_rows(bigint)')),
                false)
            """;

    @Test
    void shouldRestoreTheErasersExactlyOnRollbackAndApplyAgain() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("mentor_eraser_lock_order");
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        var before = PracticeMigrationFixture.column(database, ERASERS);
        assertThat(before).hasSize(3);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            var upgraded = PracticeMigrationFixture.column(database, ERASERS);
            assertThat(upgraded).hasSize(3).doesNotContainAnyElementsOf(before);
            assertThat(String.join("\n", upgraded))
                    .contains("PERFORM public.mentor_lock_workspace_rows($1)")
                    .contains("PERFORM 1 FROM public.mentor_event WHERE account_id = $1 ORDER BY id FOR UPDATE");
            assertThat(PracticeMigrationFixture.column(database, HELPER)).containsExactly("t");

            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, ERASERS)).isEqualTo(before);
            assertThat(PracticeMigrationFixture.column(database, HELPER)).containsExactly("f");

            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, ERASERS)).isEqualTo(upgraded);
            assertThat(PracticeMigrationFixture.column(database, HELPER)).containsExactly("t");
        }
    }
}
