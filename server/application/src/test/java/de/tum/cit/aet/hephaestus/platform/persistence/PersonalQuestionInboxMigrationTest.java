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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PersonalQuestionInboxMigrationTest {
    private static final String CHANGELOG = "-refactor-one-inbox-for-questions.xml";

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldRemoveThePersonalInboxAndKeepTheBoardRequestAndGoal(String context) throws Exception {
        String databaseName = "personal_question_inbox_" + context;
        var database = PostgreSQLTestContainer.createDatabase(databaseName);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, context, CHANGELOG);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT has_database_privilege(current_user, current_database(), 'TEMPORARY')::text
                """)).containsExactly("false");
        // The parent rows outside Mentor do not affect this cutover.
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO account(id, display_name) VALUES (979902, 'Board member');
                INSERT INTO mentor_source(id, account_id, workspace_id, binding_id, container_id,
                    native_message_id, producer, revision, state)
                VALUES ('00000000-0000-4000-8000-000000000001', 979902, 979901, 7, 'D1',
                    '1700000000.000100', 'MENTOR', '1700000000.000100', 'LIVE');
                INSERT INTO mentor_request(id, account_id, kind, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref)
                VALUES ('00000000-0000-4000-8000-000000000002', 979902, 'MESSAGE',
                    '00000000-0000-4000-8000-000000000001', 1, 'OPEN', 'SLACK', 'D1',
                    0, 0, 0, 'PERSONAL', now(), now() + interval '1 hour', '1700000000.000100', 'provider-event:1');
                INSERT INTO mentor_request(id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, board_id)
                VALUES ('00000000-0000-4000-8000-000000000003', 'REVIEW', gen_random_uuid(), gen_random_uuid(),
                    979901, 7, 'RUNNING', now(), now() + interval '1 hour', 'BOARD', 979901);
                INSERT INTO mentor_request(id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, work_place_id)
                VALUES ('00000000-0000-4000-8000-000000000005', 'REVIEW', gen_random_uuid(), gen_random_uuid(),
                    979901, 3, 'OPEN', now(), now() + interval '1 hour', 'WORK_PLACE', 979901);
                INSERT INTO personal_goal(account_id, goal_id, words, revision)
                VALUES (979902, '00000000-0000-4000-8000-000000000004', 'Write smaller tests', 4);
                INSERT INTO mentor_check_in(id, account_id, request_id, goal_id, weekday, local_time, time_zone,
                    state, revision, created_at, updated_at)
                VALUES (gen_random_uuid(), 979902, gen_random_uuid(), '00000000-0000-4000-8000-000000000004',
                    'MONDAY', '09:00', 'Europe/Berlin', 'ACTIVE', 1, now(), now());
                INSERT INTO person_data_request(id, state, scope_json, selections_json, counts_json, completed_json,
                    waiting_for, waiting_since, next_check_at, created_at, expires_at, version)
                SELECT gen_random_uuid(), state, '{"accountId":979902}',
                    '{ "mentor_request": {"rows":[]}, "personal_goal": {"rows":[]} }',
                    '{ "mentor_request": 2, "personal_goal": 1 }',
                    '{ "mentor_request": {"count":2}, "personal_goal": {"count":1} }',
                    CASE WHEN state = 'ERASING' THEN 'MENTOR_RETRACT' END,
                    CASE WHEN state = 'ERASING' THEN now() END,
                    CASE WHEN state = 'ERASING' THEN now() + interval '1 minute' END,
                    now(), now() + interval '1 day', 1
                FROM (VALUES ('PREVIEW'), ('ERASING'), ('FAILED'), ('COMPLETE')) AS requests(state);
                INSERT INTO account_export(id, account_id, status, requested_at, completed_at, expires_at, payload)
                VALUES (979903, 979902, 'READY', now(), now(), now() + interval '1 day', convert_to('export', 'UTF8'));
                """);
        var finishedRequest = PracticeMigrationFixture.column(
                database, "SELECT to_jsonb(request)::text FROM person_data_request request WHERE state = 'COMPLETE'");
        var finishedExport = PracticeMigrationFixture.column(
                database, "SELECT to_jsonb(e)::text FROM account_export AS e WHERE id = 979903");
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state FROM person_data_request
                WHERE selections_json::jsonb = '{"personal_goal":{"rows":[]}}'::jsonb
                  AND counts_json::jsonb = '{"personal_goal":1}'::jsonb
                  AND completed_json::jsonb = '{"personal_goal":{"count":1}}'::jsonb
                  AND waiting_for IS NULL AND waiting_since IS NULL AND next_check_at IS NULL
                """))
                .containsExactlyInAnyOrder("PREVIEW", "ERASING", "FAILED");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
                UPDATE person_data_request SET waiting_for = 'MENTOR_RETRACT' WHERE state = 'ERASING'
                """))
                .hasStackTraceContaining("ck_person_data_request_waiting_for");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT to_jsonb(request)::text FROM person_data_request request WHERE state = 'COMPLETE'"))
                .hasSize(1)
                .isEqualTo(finishedRequest);
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT to_jsonb(e)::text FROM account_export AS e WHERE id = 979903"))
                .hasSize(1)
                .isEqualTo(finishedExport);

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT id || ':' || coalesce(board_id::text, '') || ':' || version || ':' || state
                FROM mentor_request WHERE id IN ('00000000-0000-4000-8000-000000000002',
                    '00000000-0000-4000-8000-000000000003', '00000000-0000-4000-8000-000000000005')
                """))
                .containsExactly("00000000-0000-4000-8000-000000000003:979901:7:RUNNING");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT g.goal_id || ':' || g.words || ':' || g.revision || ':' || c.state
                FROM personal_goal g JOIN mentor_check_in c USING (account_id, goal_id)
                WHERE g.account_id = 979902
                """))
                .containsExactly("00000000-0000-4000-8000-000000000004:Write smaller tests:4:ACTIVE");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'
                    AND table_name IN ('mentor_source', 'mentor_place', 'mentor_message', 'mentor_effect',
                        'mentor_owner', 'reply_coverage', 'person_data_external_removal')
                """)).isEmpty();
    }
}
