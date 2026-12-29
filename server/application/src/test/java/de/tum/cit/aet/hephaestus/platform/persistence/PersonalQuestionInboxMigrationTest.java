package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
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
                VALUES ('00000000-0000-4000-8000-000000000003', 'REVIEW',
                    '00000000-0000-4000-8000-000000000006', '00000000-0000-4000-8000-000000000007',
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
        seedBoardHistoryAndCalls(database);
        String calls = """
                SELECT (to_jsonb(c) - 'run_id')::text
                FROM llm_usage_event c WHERE id IN ('00000000-0000-4000-8000-000000000019',
                    '00000000-0000-4000-8000-000000000020') ORDER BY id
                """;
        var callDetails = PracticeMigrationFixture.column(database, calls);
        assertThat(callDetails).hasSize(2);
        String openReview = "SELECT to_jsonb(r)::text FROM review r WHERE id = '00000000-0000-4000-8000-000000000007'";
        var reviewDetails = PracticeMigrationFixture.column(database, openReview);
        assertThat(reviewDetails).hasSize(1);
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
        assertThat(PracticeMigrationFixture.column(database, openReview)).isEqualTo(reviewDetails);
        assertThat(PracticeMigrationFixture.column(database, calls)).isEqualTo(callDetails);
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT (run_id IS NULL)::text
                FROM llm_usage_event WHERE id IN ('00000000-0000-4000-8000-000000000019',
                    '00000000-0000-4000-8000-000000000020')
                """)).containsExactly("true", "true");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT run_id::text FROM llm_usage_event WHERE id = '00000000-0000-4000-8000-000000000022'
                """))
                .containsExactly("00000000-0000-4000-8000-000000000021");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT disposition || '/' || id FROM mentor_event WHERE board_id = 979901 ORDER BY id
                """))
                .containsExactly(
                        "OPENED/00000000-0000-4000-8000-000000000006", "OPENED/00000000-0000-4000-8000-000000000010");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state || '/' || id FROM mentor_request WHERE board_id = 979901 ORDER BY id
                """))
                .containsExactly(
                        "RUNNING/00000000-0000-4000-8000-000000000003", "FAILED/00000000-0000-4000-8000-000000000009");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state || '/' || id FROM mentor_attempt WHERE board_id = 979901 ORDER BY id
                """))
                .containsExactly("LEASED/00000000-0000-4000-8000-000000000015");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT 'basis/' || attempt_id FROM mentor_attempt_basis WHERE board_id = 979901
                UNION ALL
                SELECT 'edge/' || attempt_id FROM mentor_attempt_basis_edge WHERE board_id = 979901
                """))
                .containsExactlyInAnyOrder(
                        "basis/00000000-0000-4000-8000-000000000015", "edge/00000000-0000-4000-8000-000000000015");
    }

    private static void seedBoardHistoryAndCalls(TestDatabase database) {
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (979901, 'inbox-board', 'Inbox board', 'inbox-board', 'ORG', 'ACTIVE');
                INSERT INTO captured_work(id, workspace_id, kind, source_key, created_at)
                VALUES (979901, 979901, 'design.board', gen_random_uuid(), now());
                INSERT INTO item(id, workspace_id, kind, source_id, created_at)
                VALUES (979901, 979901, 'design.board', 979901, now());
                INSERT INTO review(id, workspace_id, item_id, item_kind, kind, item_version, origin, ordered_at,
                    version_kind, audience, requested_by_id, feedback_producer, status, completed_at)
                VALUES ('00000000-0000-4000-8000-000000000007', 979901, 979901, 'design.board',
                    'ITEM', 'test:1', 'REQUEST', now(), 'SUBMITTED_VERSION', 'BOARD', 979902, 'BOARD', 'COMPLETE', now());

                INSERT INTO mentor_request(id, kind, event_id, review_id, workspace_id, version, state, end_reason,
                    opened_at, settled_at, deadline, owner_kind, board_id)
                VALUES
                    ('00000000-0000-4000-8000-000000000009', 'REVIEW', '00000000-0000-4000-8000-000000000010',
                     gen_random_uuid(), 979901, 1, 'FAILED', 'PROVIDER_REFUSED', now(), now(), now(), 'BOARD', 979901),
                    ('00000000-0000-4000-8000-000000000011', 'REVIEW', '00000000-0000-4000-8000-000000000013',
                     gen_random_uuid(), 979901, 1, 'STOPPED', 'STOPPED', now(), now(), now(), 'BOARD', 979901);
                INSERT INTO mentor_event(id, kind, disposition, reason, request_id, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, board_id)
                SELECT event_id, 'REVIEW_SEALED', 'OPENED', NULL, id, workspace_id, review_id, gen_random_uuid(),
                    repeat('a', 64), now(), now(), 'BOARD', board_id
                FROM mentor_request WHERE owner_kind = 'BOARD' AND board_id = 979901;
                INSERT INTO mentor_event(id, kind, disposition, reason, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, board_id)
                VALUES ('00000000-0000-4000-8000-000000000008', 'REVIEW_SEALED', 'RECORDED', 'NO_REQUEST',
                    979901, gen_random_uuid(), gen_random_uuid(), repeat('a', 64), now(), now(), 'BOARD', 979901);

                INSERT INTO agent_run(id, workspace_id, account_id, holder, kind, band, concurrency_key, deadline,
                    authorization_stamp, state, started_at, lease_epoch, leased_until)
                VALUES
                    ('00000000-0000-4000-8000-000000000017', NULL, 979902, 'SERVER', 'ANSWER', 'INTERACTIVE',
                     'place:00000000-0000-4000-8000-000000000002', now() + interval '1 hour', '{"account":0}',
                     'LEASED', now(), 1, now() + interval '1 hour'),
                    ('00000000-0000-4000-8000-000000000018', 979901, NULL, 'SERVER', 'FEEDBACK', 'BACKGROUND',
                     'board:979901', now() + interval '1 hour', '{"workspace":0}', 'LEASED', now(), 1, now() + interval '1 hour'),
                    ('00000000-0000-4000-8000-000000000021', 979901, NULL, 'SANDBOX', 'REVIEW', 'BACKGROUND',
                     'review:979901', now() + interval '1 hour', '{"workspace":0}', 'LEASED', now(), 1, now() + interval '1 hour');
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, end_reason,
                    claims, lease_epoch, due_at, deadline, created_at, ended_at, owner_kind, workspace_id, board_id, run_id)
                VALUES
                    ('00000000-0000-4000-8000-000000000012', NULL, '00000000-0000-4000-8000-000000000009',
                     1, 'BACKGROUND', 'ENDED', 'CONTINUED', 1, 1, now(), now(), now(), now(), 'BOARD', 979901, 979901, NULL),
                    ('00000000-0000-4000-8000-000000000014', NULL, '00000000-0000-4000-8000-000000000011',
                     1, 'BACKGROUND', 'ENDED', 'ANSWERED', 1, 1, now(), now(), now(), now(), 'BOARD', 979901, 979901, NULL),
                    ('00000000-0000-4000-8000-000000000015', NULL, '00000000-0000-4000-8000-000000000003',
                     7, 'BACKGROUND', 'LEASED', NULL, 1, 1, now(), now() + interval '1 hour', now(), NULL,
                     'BOARD', 979901, 979901, '00000000-0000-4000-8000-000000000018'),
                    ('00000000-0000-4000-8000-000000000016', 979902, '00000000-0000-4000-8000-000000000002',
                     1, 'INTERACTIVE', 'LEASED', NULL, 1, 1, now(), now() + interval '1 hour', now(), NULL,
                     'PERSONAL', NULL, NULL, '00000000-0000-4000-8000-000000000017');
                INSERT INTO mentor_attempt_basis(attempt_id, owner_kind, workspace_id, board_id, recorded_at)
                SELECT id, owner_kind, workspace_id, board_id, now()
                FROM mentor_attempt WHERE owner_kind = 'BOARD' AND board_id = 979901;
                INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, owner_kind, workspace_id, board_id, kind, ref_id)
                SELECT attempt_id, 0, owner_kind, workspace_id, board_id, 'REVIEW', gen_random_uuid()::text
                FROM mentor_attempt_basis WHERE owner_kind = 'BOARD' AND board_id = 979901;

                -- The usage rows use their real agreement, pricing and foreign key triggers.
                SET session_replication_role = origin;
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, source_attempt, run_id,
                    lease_epoch, model_kind, funding_source, payer_account_id, call_state, initial_pricing_state,
                    pricing_state, input_tokens, output_tokens, cost_usd, cost_bound_usd, settle_after, occurred_at, started_at)
                VALUES
                    ('00000000-0000-4000-8000-000000000019', NULL, 'PERSONAL_CONVERSATION', 'PERSONAL_CONVERSATION',
                     '00000000-0000-4000-8000-000000000016', 1, '00000000-0000-4000-8000-000000000017', 1, 'CHAT',
                     'INSTANCE', 979902, 'ENDED', 'PRICED', 'PRICED', 30, 20, 0.125, 1, now(), now(), now()),
                    ('00000000-0000-4000-8000-000000000020', 979901, 'MENTOR_ATTEMPT', 'MENTOR_ATTEMPT',
                     '00000000-0000-4000-8000-000000000015', 1, '00000000-0000-4000-8000-000000000018', 1, 'CHAT',
                     'WORKSPACE', NULL, 'OPEN', 'PRICED', 'PRICED', 0, 0, 0, 0.5,
                     now() + interval '1 hour', now(), now()),
                    ('00000000-0000-4000-8000-000000000022', 979901, 'PRACTICE_REVIEW', 'REVIEW_JOB',
                     gen_random_uuid(), 1, '00000000-0000-4000-8000-000000000021', 1, 'CHAT',
                     'WORKSPACE', NULL, 'ENDED', 'PRICED', 'PRICED', 40, 25, 0.250, 1, now(), now(), now());
                """);
    }
}
