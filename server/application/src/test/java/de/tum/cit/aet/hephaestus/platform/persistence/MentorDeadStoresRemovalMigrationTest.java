package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The stopped upgrade that drops the mentor answer votes and check-in occurrences: an open, a failed and a completed
 * erasure lose those two stores' selections, counts and receipts and keep their state and every other store. The new
 * server, which no longer registers the two stores, can then continue the open one, resume the failed one and read the
 * completed one. The places and messages stay, with their rows.
 */
@Tag("database")
class MentorDeadStoresRemovalMigrationTest {
    private static final String CHANGELOG = "-chore-mentor-dead-stores.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRemoveOnlyTheDroppedMentorStoresFromEachErasure(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("mentor_dead_stores_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        String open = UUID.randomUUID().toString();
        String failed = UUID.randomUUID().toString();
        String complete = UUID.randomUUID().toString();
        String other = UUID.randomUUID().toString();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO person_data_request(id,state,created_at,expires_at,version,selections_json,counts_json,
                    completed_json)
                VALUES('%1$s','ERASING',now(),now() + interval '1 day',0,
                    '{"mentor_check_in":{"rows":[]},"mentor_place":{"rows":[]},"mentor_message":{"rows":[]},
                        "mentor_answer_vote":{"rows":[]}}',
                    '{"mentor_check_in":1,"mentor_place":2,"mentor_message":3,"mentor_check_in_occurrence":4}',
                    '{"mentor_answer_vote":{"count":1},"mentor_check_in":{"count":1}}'),
                      ('%2$s','FAILED',now(),now() + interval '1 day',0,
                    '{"mentor_answer_vote":{"rows":[]},"mentor_check_in_occurrence":{"rows":[]}}',
                    '{"mentor_answer_vote":1,"mentor_check_in_occurrence":2}','{}'),
                      ('%3$s','PREVIEW',now(),now() + interval '1 day',0,NULL,'{"mentor_check_in":3}','{}'),
                      ('%4$s','COMPLETE',now(),now() + interval '1 day',0,
                    '{"mentor_message":{"rows":[]},"mentor_check_in":{"rows":[]}}',
                    '{"mentor_message":2,"mentor_check_in":1,"mentor_answer_vote":1}',
                    '{"mentor_message":{"count":2},"mentor_check_in":{"count":1},
                        "mentor_check_in_occurrence":{"count":1}}');
                """.formatted(open, failed, other, complete));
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
                SELECT gen_random_uuid(), place.account_id, place.id, 'ANSWER', 'answer-1', request.id,
                    'Use a guard clause.', now() FROM place, request;
                """);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT selections_json::jsonb = '{"mentor_check_in":{"rows":[]},"mentor_place":{"rows":[]},
                        "mentor_message":{"rows":[]}}'::jsonb
                    AND counts_json::jsonb = '{"mentor_check_in":1,"mentor_place":2,"mentor_message":3}'::jsonb
                    AND completed_json::jsonb = '{"mentor_check_in":{"count":1}}'::jsonb
                FROM person_data_request WHERE id='%s'
                """.formatted(open)))
                .as("the open erasure names only the stores that the server registers")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT selections_json::jsonb = '{}'::jsonb AND counts_json::jsonb = '{}'::jsonb
                    AND completed_json = '{}'
                FROM person_data_request WHERE id='%s'
                """.formatted(failed)))
                .as("a failed erasure can resume without the dropped stores")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT selections_json IS NULL AND counts_json='{"mentor_check_in":3}' AND completed_json='{}'
                FROM person_data_request WHERE id='%s'
                """.formatted(other)))
                .as("a request without the stores is not rewritten")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT selections_json::jsonb = '{"mentor_message":{"rows":[]},"mentor_check_in":{"rows":[]}}'::jsonb
                    AND counts_json::jsonb = '{"mentor_message":2,"mentor_check_in":1}'::jsonb
                    AND completed_json::jsonb = '{"mentor_message":{"count":2},"mentor_check_in":{"count":1}}'::jsonb
                FROM person_data_request WHERE id='%s'
                """.formatted(complete)))
                .as("a completed erasure keeps its receipts of the stores that remain")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT id || ' ' || state FROM person_data_request
                WHERE jsonb_exists_any(COALESCE(selections_json, '{}')::jsonb || counts_json::jsonb
                    || completed_json::jsonb, ARRAY['mentor_answer_vote', 'mentor_check_in_occurrence'])
                """))
                .as("no request names a dropped store")
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state FROM person_data_request WHERE id IN ('%s','%s','%s') ORDER BY state
                """.formatted(open, failed, complete)))
                .as("each erasure keeps its state")
                .containsExactly("COMPLETE", "ERASING", "FAILED");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT to_regclass('public.mentor_answer_vote') IS NULL
                    AND to_regclass('public.mentor_check_in_occurrence') IS NULL
                """))
                .as("the two stores are gone")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT m.text FROM public.mentor_message m JOIN public.mentor_place p ON p.id = m.place_id
                """))
                .as("a place and its message stay")
                .containsExactly("Use a guard clause.");
    }
}
