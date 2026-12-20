package de.tum.cit.aet.hephaestus.platform.persistence;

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

/** The rollback keeps every place and message: it refuses while a place exists, and removes the store otherwise. */
@Tag("database")
class MentorPlaceStoreMigrationTest {
    private static final String CHANGELOG = "-feat-mentor-place-store.xml";
    private static final String CONTEXT = "prod";

    @Test
    void shouldRollBackOnlyWhileThePlaceStoreIsEmpty() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("mentor_place_store");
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
                    INSERT INTO public.account (display_name, status) VALUES ('Place owner', 'ACTIVE') RETURNING id
                ), source AS (
                    INSERT INTO public.mentor_source (id, account_id, workspace_id, container_id, native_message_id,
                        producer, revision, state, transport)
                    SELECT gen_random_uuid(), id, 1, 'P1', 'event-1', 'MENTOR', '1', 'LIVE', 'APP' FROM owner
                    RETURNING id, account_id
                ), request AS (
                    INSERT INTO public.mentor_request (id, account_id, source_id, version, state, audience_transport,
                        audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                        scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref,
                        delivery_generation)
                    SELECT gen_random_uuid(), account_id, id, 1, 'OPEN', 'APP', 'P1', 1, 0, 0, 'PERSONAL', now(),
                        now() + interval '1 hour', '1', 'app-message:1', 0 FROM source
                    RETURNING id, account_id
                ), place AS (
                    INSERT INTO public.mentor_place (id, account_id, kind, created_at)
                    SELECT gen_random_uuid(), account_id, 'APP', now() FROM request
                    RETURNING id, account_id
                )
                INSERT INTO public.mentor_message (id, account_id, place_id, kind, native_id, request_id, text,
                    created_at)
                SELECT gen_random_uuid(), place.account_id, place.id, 'QUESTION', 'event-1', request.id,
                    'How do I split this change?', now() FROM place, request;
                """);

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
            liquibase.getDatabase().rollback();
            assertThat(PracticeMigrationFixture.column(database, "SELECT text FROM public.mentor_message"))
                    .containsExactly("How do I split this change?");

            PracticeMigrationFixture.execute(database, "DELETE FROM public.mentor_place");
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                SELECT to_regclass('public.mentor_place') IS NULL
                   AND to_regclass('public.mentor_message') IS NULL
                   AND to_regprocedure('public.mentor_erase_places(bigint, boolean)') IS NULL
                """)).containsExactly("t");
        }
    }
}
