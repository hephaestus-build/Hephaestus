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

/**
 * The rollback keeps every app question: it refuses while a source has no workspace or a message holds its number and
 * page, and otherwise restores the schema and the purge function before the app intake.
 */
@Tag("database")
class MentorAppIntakeMigrationTest {
    private static final String CHANGELOG = "-feat-mentor-app-intake.xml";
    private static final String CONTEXT = "prod";
    private static final String PURGE_ERASES_ONLY_TEAM_AND_SLACK_ROWS = """
            SELECT (prosrc LIKE '%(owner_kind = ''TEAM'' OR transport = ''SLACK'')%')::text FROM pg_proc
            WHERE proname = 'mentor_erase_workspace'
            """;

    @Test
    void shouldRollBackOnlyWhileNoAppQuestionNeedsTheNewColumns() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("mentor_app_intake");
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, PURGE_ERASES_ONLY_TEAM_AND_SLACK_ROWS))
                    .as("the purge keeps a person's app questions")
                    .containsExactly("true");
            PracticeMigrationFixture.execute(database, """
                INSERT INTO public.account (display_name, status) VALUES ('Asker', 'ACTIVE');
                INSERT INTO public.mentor_source (id, account_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport)
                SELECT gen_random_uuid(), id, NULL, 'P1', 'event-1', 'MENTOR', '1', 'LIVE', 'APP'
                FROM public.account WHERE display_name = 'Asker';
                """);

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .as("a personal app question has no workspace to restore")
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
            liquibase.getDatabase().rollback();

            PracticeMigrationFixture.execute(database, """
                UPDATE public.mentor_source SET workspace_id = 1;
                WITH request AS (
                    INSERT INTO public.mentor_request (id, account_id, source_id, version, state, audience_transport,
                        audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                        scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref,
                        delivery_generation)
                    SELECT gen_random_uuid(), account_id, id, 1, 'OPEN', 'APP', 'P1', 1, 0, 0, 'PERSONAL', now(),
                        now() + interval '1 hour', '1', 'event-1', 0 FROM public.mentor_source
                    RETURNING id, account_id
                ), place AS (
                    INSERT INTO public.mentor_place (id, account_id, kind, created_at)
                    SELECT gen_random_uuid(), account_id, 'APP', now() FROM request
                    RETURNING id, account_id
                )
                INSERT INTO public.mentor_message (id, account_id, place_id, kind, native_id, request_id, seq, text,
                    page_context, created_at)
                SELECT gen_random_uuid(), place.account_id, place.id, 'QUESTION', 'event-1', request.id, 1,
                    'How do I start?', 'Goals', now() FROM place, request;
                """);

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .as("a message holds its number and page")
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
            liquibase.getDatabase().rollback();
            assertThat(PracticeMigrationFixture.column(database, "SELECT page_context FROM public.mentor_message"))
                    .containsExactly("Goals");

            PracticeMigrationFixture.execute(database, "DELETE FROM public.mentor_message");
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                SELECT (SELECT is_nullable FROM information_schema.columns
                        WHERE table_schema = 'public' AND table_name = 'mentor_source' AND column_name = 'workspace_id')
                    || ':' || (SELECT count(*) FROM information_schema.columns WHERE table_schema = 'public'
                        AND column_name IN ('seq', 'page_context', 'last_seq')
                        AND table_name IN ('mentor_message', 'mentor_place'))
                    || ':' || (to_regclass('public.uk_mentor_source_app_event') IS NULL)
                """)).containsExactly("NO:0:true");
            assertThat(PracticeMigrationFixture.column(database, PURGE_ERASES_ONLY_TEAM_AND_SLACK_ROWS))
                    .as("the rollback restores the purge of every source of the workspace")
                    .containsExactly("false");
        }
    }
}
