package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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

/**
 * The stopped upgrade that deletes the questions, answers, decisions and guidance of the teams for good, and the team
 * feedback that was written from one of them. Other feedback, a person's own questions and every other store stay.
 */
@Tag("database")
class TeamQuestionsRemovalMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-team-questions.xml";

    /**
     * One team of workspace 979901. Account 979902 asked a question there and one in their own conversation, account
     * 979903 recorded a decision, and account 979904 did neither. The rows need no parents, because the replica role skips the foreign keys. The body of each
     * team message says what must happen to it.
     */
    private static final String EARLIER_ROWS = """
            SET session_replication_role = replica;
            INSERT INTO account(id, display_name) VALUES (979902, 'A member'), (979903, 'Who decided'), (979904, 'Another member');
            INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, author_account_id, body, created_at)
            VALUES (pg_temp.key(1), 979901, pg_temp.key(90), pg_temp.key(91), 1, 'MEMBER', 979902, 'goes: question', now());
            INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, request_id, status, body, body_digest,
                created_at)
            SELECT pg_temp.key(n), 979901, pg_temp.key(90), pg_temp.key(91 + n), 1, kind, gen_random_uuid(), 'COMPOSED', body,
                repeat('a', 64), now()
            FROM (VALUES (2, 'ANSWER', 'goes: answer'),
                (3, 'REVIEW_FEEDBACK', 'stays'),
                (4, 'REVIEW_FEEDBACK', 'goes: on a decision'),
                (5, 'REVIEW_FEEDBACK', 'goes: on guidance'),
                (6, 'REVIEW_FEEDBACK', 'goes: on a question')) message(n, kind, body);
            INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, request_id, status, created_at)
            VALUES (pg_temp.key(7), 979901, pg_temp.key(90), pg_temp.key(98), 1, 'REVIEW_FEEDBACK', gen_random_uuid(),
                'NOT_COMPOSED', now());
            INSERT INTO team_message_source(message_id, ordinal, workspace_id, team_id, kind, ref_id, ref_revision, ref_at,
                cited)
            SELECT pg_temp.key(n), ordinal, 979901, pg_temp.key(90), kind, gen_random_uuid()::text, '1', now(), false
            FROM (VALUES (2, 0, 'MESSAGE'), (3, 0, 'RESULT'), (3, 1, 'VERSION'), (4, 0, 'RESULT'), (4, 1, 'DECISION'),
                (5, 0, 'ADVICE'), (6, 0, 'MESSAGE')) source(n, ordinal, kind);
            INSERT INTO team_decision(id, workspace_id, team_id, root_id, version_id, practice_id, problem_identity, state,
                note, decided_by, decided_at)
            VALUES (pg_temp.key(10), 979901, pg_temp.key(90), pg_temp.key(10), gen_random_uuid(), 1, 'key:a', 'OPEN',
                'We keep it', 979903, now());
            INSERT INTO team_advice(id, workspace_id, team_id, practice_id, state, version, created_at)
            VALUES (pg_temp.key(11), 979901, pg_temp.key(90), 1, 'CURRENT', 0, now());
            INSERT INTO team_advice_revision(id, workspace_id, team_id, advice_id, number, text, review_id, cited_count,
                source_count, written_at)
            VALUES (pg_temp.key(12), 979901, pg_temp.key(90), pg_temp.key(11), 1, 'Guidance', gen_random_uuid(), 1, 1, now());
            INSERT INTO team_advice_source(id, workspace_id, team_id, revision_id, result_id, version_id, cited, ordinal)
            VALUES (gen_random_uuid(), 979901, pg_temp.key(90), pg_temp.key(12), gen_random_uuid(), gen_random_uuid(), true, 0);
            INSERT INTO team_advice_decision_source(id, workspace_id, team_id, revision_id, decision_id)
            VALUES (gen_random_uuid(), 979901, pg_temp.key(90), pg_temp.key(12), pg_temp.key(10));

            INSERT INTO mentor_source(id, account_id, workspace_id, owner_kind, team_id, review_id, container_id,
                native_message_id, producer, revision, state, transport)
            SELECT pg_temp.key(n), 979902, 979901, owner_kind, team_id, review_id, 'thread', n::text, 'MENTOR', '1', 'LIVE',
                'APP'
            FROM (VALUES (20, 'TEAM', pg_temp.key(90), pg_temp.key(92)), (21, 'PERSONAL', NULL::uuid, NULL::uuid))
                source(n, owner_kind, team_id, review_id);
            INSERT INTO mentor_request(id, account_id, workspace_id, owner_kind, team_id, review_id, source_id, kind,
                version, audience_transport, audience_container_id, scope_account_generation, scope_reader_epoch,
                scope_consent_epoch, scope_authority, admitted_revision, admitted_source_ref, opened_at, deadline, state)
            SELECT pg_temp.key(n + 10), 979902, 979901, owner_kind, team_id, review_id, pg_temp.key(n), 'MESSAGE', 1, 'APP',
                'thread', 0, 0, 0, 'PERSONAL', '1', n::text, now(), now() + interval '1 day', 'OPEN'
            FROM (VALUES (20, 'TEAM', pg_temp.key(90), pg_temp.key(92)), (21, 'PERSONAL', NULL::uuid, NULL::uuid))
                source(n, owner_kind, team_id, review_id);
            INSERT INTO mentor_event(id, kind, disposition, workspace_id, review_id, job_id, admission_digest, occurred_at,
                received_at, owner_kind, team_id)
            VALUES (pg_temp.key(42), 'REVIEW_SEALED', 'PENDING', 979901, gen_random_uuid(), gen_random_uuid(), 'digest',
                now(), now(), 'TEAM', pg_temp.key(90));
            INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, team_id, workspace_id, kind,
                ref_id, bounded)
            SELECT pg_temp.key(50), ordinal, NULL, 'TEAM', pg_temp.key(90), 979901, kind, gen_random_uuid()::text, false
            FROM (VALUES (0, 'REVIEW'), (1, 'RESULT'), (2, 'DECISION'), (3, 'ADVICE'), (4, 'MESSAGE')) edge(ordinal, kind);
            INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, kind, ref_id, bounded)
            VALUES (pg_temp.key(51), 5, 979902, 'PERSONAL', 'MESSAGE', gen_random_uuid()::text, false);

            INSERT INTO account_export(account_id, status, expires_at, payload)
            SELECT account_id, 'READY', now() + interval '1 day', convert_to('{}', 'UTF8')
            FROM (VALUES (979902), (979903), (979904)) export(account_id);
            INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json, counts_json,
                completed_json)
            VALUES (pg_temp.key(60), 'ERASING', now(), now() + interval '1 day', 0,
                '{"team_advice_revision":{"rows":[]},"team_decision":{"rows":[]},"team_message":{"rows":[]},
                  "result":{"rows":[]}}',
                '{"team_advice_revision":2,"team_decision":1,"team_message":4,"result":3}',
                '{"team_decision":{"count":1},"result":{"count":3}}'),
                (pg_temp.key(61), 'COMPLETE', now(), now() + interval '1 day', 0, NULL, '{"team_decision":1}',
                '{"team_decision":{"count":1}}');
            """;

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldDeleteWhatTheTeamsStoredAndTheFeedbackThatRestsOnItAndKeepEverythingElse(String context)
            throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("team_questions_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                CREATE FUNCTION pg_temp.key(n integer) RETURNS uuid LANGUAGE sql IMMUTABLE
                    AS $$ SELECT ('00000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid $$;
                """ + EARLIER_ROWS);

        upgradeOnly(database, context);

        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT coalesce(body, status) FROM team_message ORDER BY id"))
                .containsExactly("stays", "NOT_COMPOSED");
        assertThat(PracticeMigrationFixture.column(database, "SELECT kind FROM team_message_source ORDER BY ordinal"))
                .containsExactly("RESULT", "VERSION");
        for (String table : new String[] {"mentor_source", "mentor_request"}) {
            assertThat(PracticeMigrationFixture.column(database, "SELECT owner_kind FROM " + table))
                    .as("the person's own question in %s", table)
                    .containsExactly("PERSONAL");
        }
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT owner_kind || ' ' || kind FROM mentor_event ORDER BY id"))
                .as("the finished review still waits for its feedback")
                .containsExactly("TEAM REVIEW_SEALED");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT owner_kind || ' ' || kind FROM mentor_attempt_basis_edge ORDER BY ordinal"))
                .containsExactly("TEAM REVIEW", "TEAM RESULT", "PERSONAL MESSAGE");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT account_id || ' ' || status FROM account_export ORDER BY account_id"))
                .as("each finished export with a deleted question or decision ends")
                .containsExactly("979902 EXPIRED", "979903 EXPIRED", "979904 READY");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT concat_ws(' ', state, selections_json, counts_json, completed_json)"
                                + " FROM person_data_request ORDER BY id"))
                .as("an unfinished erasure goes on without the removed stores, and a complete one keeps its receipt")
                .containsExactly(
                        "ERASING {\"result\": {\"rows\": []}} {\"result\": 3} {\"result\": {\"count\": 3}}",
                        "COMPLETE {\"team_decision\":1} {\"team_decision\":{\"count\":1}}");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT relname FROM pg_class WHERE relnamespace = 'public'::regnamespace
                    AND relname ~ '^(team_advice|team_decision)'
                UNION ALL SELECT proname FROM pg_proc WHERE pronamespace = 'public'::regnamespace
                    AND (proname ~ 'team_(advice|decision)' OR prosrc ~ 'team_(advice|decision)')
                """))
                .as("no table and no function names a decision or guidance")
                .isEmpty();
    }

    private static void upgradeOnly(TestDatabase database, String context) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
        }
    }
}
