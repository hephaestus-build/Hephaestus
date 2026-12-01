package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The rollback keeps every check-in: it refuses while one exists, and removes the store otherwise. */
@Tag("database")
class MentorCheckInStoreMigrationTest {
    private static final String CHANGELOG = "-feat-mentor-check-in-store.xml";
    private static final String CONTEXT = "prod";

    @Test
    void shouldRollBackOnlyWhileTheCheckInStoreIsEmpty() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("mentor_check_in_store");
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            PracticeMigrationFixture.execute(database, """
                WITH owner AS (
                    INSERT INTO public.account (display_name, status) VALUES ('Check-in owner', 'ACTIVE') RETURNING id
                ), checkIn AS (
                    INSERT INTO public.mentor_check_in (id, account_id, request_id, weekday, local_time, time_zone,
                        state, revision, created_at, updated_at)
                    SELECT gen_random_uuid(), id, gen_random_uuid(), 'MONDAY', '09:00', 'Europe/Berlin', 'ACTIVE', 1,
                        now(), now() FROM owner
                    RETURNING id, account_id
                )
                INSERT INTO public.mentor_check_in_occurrence (id, account_id, check_in_id, due_key, due_at, outcome,
                    created_at)
                SELECT gen_random_uuid(), account_id, id, '2026-12-07', now(), 'NOTICE', now() FROM checkIn;
                """);

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
            liquibase.getDatabase().rollback();
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT due_key FROM public.mentor_check_in_occurrence"))
                    .containsExactly("2026-12-07");

            PracticeMigrationFixture.execute(database, "DELETE FROM public.mentor_check_in");
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                SELECT to_regclass('public.mentor_check_in') IS NULL
                   AND to_regclass('public.mentor_check_in_occurrence') IS NULL
                """)).containsExactly("t");
        }
    }
}
