package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The stopped upgrade that deletes the team projects for good, with their boards, reviews, results and feedback. The
 * boards that members sent for themselves become boards of the workspace, and everything else stays. The seed describes
 * the rows.
 */
@Tag("database")
class TeamProjectsRemovalMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-team-projects.xml";
    private static final String USED = "SELECT concat_ws(' ', sum(cost_usd), sum(input_tokens + output_tokens))"
            + " FROM llm_usage_event WHERE workspace_id = 979800";

    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before"})
    void shouldDeleteWhatTheTeamsStoredAndKeepEverythingElse(String release) throws Exception {
        var owner = PostgreSQLTestContainer.createDatabase("team_projects_" + release);
        if (release.equals("before"))
            PracticeMigrationFixture.upgradeBefore(owner, "prod", "-feat-convert-practice-scripts.xml");
        else
            update(owner, liquibase -> liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression()));
        PracticeMigrationFixture.execute(owner, script("seed"));
        var used = PracticeMigrationFixture.column(owner, USED);
        assertThat(used).containsExactly("1.500000 660");

        // As in an upgrade: the login that owns the schema is no superuser.
        PostgreSQLTestContainer.applyDatabaseRoles("team_projects_" + release);
        update(PostgreSQLTestContainer.asOwner(owner), liquibase -> liquibase.update(new Contexts("prod")));

        PracticeMigrationFixture.execute(owner, script("expect"));
        assertThat(PracticeMigrationFixture.column(owner, USED))
                .as("what the workspace used of AI, also for the deleted reviews")
                .isEqualTo(used);
        // The baseline has no such record and no captured board.
        if (release.equals("baseline")) return;
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', p.kind, p.state, v.number, v.definition #>> '{reads,contract}',
                    v.definition #>> '{reads,sources,0,source}')
                FROM practice p JOIN practice_version v ON v.practice_id = p.id AND v.workspace_id = p.workspace_id
                WHERE p.workspace_id = 979800 AND p.id = 979801 ORDER BY v.number
                """))
                .containsExactly(
                        "design.board STOPPED 1 3.3.0 design.work.elements",
                        "design.board STOPPED 2 3.3.0 design.work.elements");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT v.definition->>'script' FROM practice p JOIN practice_version v ON v.id = p.current_version_id
                WHERE p.id = 979801 AND p.state = 'STOPPED' AND v.workflow_version_id IS NULL
                    AND v.definition->>'script' LIKE '%@hephaestus/practice-scripts/team%'
                """)).hasSize(1);
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT w.workflow_key FROM practice p JOIN practice_version v ON v.id = p.current_version_id
                JOIN workflow_version w ON w.id = v.workflow_version_id AND w.workspace_id = v.workspace_id
                JOIN catalog_entry e ON e.slug = p.catalog_slug AND e.entry_type = 'PRACTICE'
                WHERE p.id = 979802 AND p.state = 'ACTIVE' AND v.definition->>'script' IS NULL
                    AND w.files = p.catalog_base#>'{workflow,files}'
                    AND w.files = e.definition#>'{workflow,files}' AND w.files = e.base#>'{workflow,files}'
                """)).containsExactly("states-how-to-verify-the-change");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT row_name FROM (
                    SELECT 'workflow_version ' || id AS row_name, files::text AS content FROM workflow_version
                    UNION ALL SELECT 'practice_version ' || v.id, CASE WHEN p.state = 'STOPPED'
                        THEN (v.definition - 'script')::text ELSE v.definition::text END
                    FROM practice_version v JOIN practice p ON p.id = v.practice_id AND p.workspace_id = v.workspace_id
                    UNION ALL SELECT 'catalog_base ' || id, catalog_base::text FROM practice
                    UNION ALL SELECT 'catalog_entry ' || slug, concat_ws(' ', kind, definition, base) FROM catalog_entry
                ) stored WHERE content ~ 'team[.]board|team[.]work[.]elements|kits/team|practice-scripts/team'
                ORDER BY row_name
                """))
                .containsExactly("catalog_base 979801", "catalog_entry old-board-check");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT p.catalog_slug FROM practice p JOIN catalog_entry e ON e.slug = p.catalog_slug
                JOIN practice_version v ON v.id = p.current_version_id AND v.workspace_id = p.workspace_id
                WHERE p.id = 979801 AND e.entry_type = 'PRACTICE' AND e.kind = 'design.board'
                    AND p.catalog_base#>>'{definition,script}' = v.definition->>'script'
                    AND e.definition#>>'{definition,script}' = v.definition->>'script'
                    AND concat_ws(' ', p.catalog_base #- '{definition,script}',
                        e.definition #- '{definition,script}', e.base)
                        !~ 'team[.]board|team[.]work[.]elements|kits/team|practice-scripts/team'
                """)).containsExactly("old-board-check");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', c.note, f.path)
                FROM calibration_capture c JOIN calibration_file f
                  ON f.workspace_id = c.workspace_id AND f.capture_id = c.id
                WHERE c.workspace_id = 979800 ORDER BY c.id
                """))
                .containsExactly(
                        "Pull request note context/source.txt",
                        "Issue note context/source.txt",
                        "Private board note context/source.txt");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id FROM review WHERE id = '00000000-0000-4000-8000-000097980012'
                """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', right(id::text, 3), content ->> 'output')
                FROM review_step WHERE workspace_id = 979800 ORDER BY id
                """)).containsExactly("904 stays", "905 stays", "906 stays");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT stop_reason FROM review WHERE id = '00000000-0000-4000-8000-000097980014'
                """)).containsExactly("EVIDENCE_NOT_READ");
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT audience FROM review_feedback WHERE workspace_id = 979800"))
                .containsExactly("PERSON");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', w.id, v.account_id) FROM captured_work w JOIN captured_version v ON v.work_id = w.id
                WHERE w.workspace_id = 979800 AND v.workspace_id = 979800 ORDER BY w.id
                """))
                .as("each member's board and its sender")
                .containsExactly("979804 979801", "979805 979802");
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT DISTINCT source_key FROM captured_work WHERE workspace_id = 979800"))
                .as("the key on the board opens neither review of the time when only its sender could read it")
                .hasSize(2)
                .doesNotContain("00000000-0000-4000-8000-000097980700");

        PracticeMigrationFixture.execute(owner, """
                DELETE FROM captured_version WHERE workspace_id = 979800 AND work_id = 979804
                """);
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT note FROM calibration_capture WHERE workspace_id = 979800 ORDER BY id
                """)).containsExactly("Pull request note", "Issue note");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT capture_id FROM calibration_file WHERE workspace_id = 979800 ORDER BY capture_id
                """)).hasSize(2);
    }

    @Test
    void shouldGoOnWithAnUnfinishedErasureAndKeepTheReceiptOfAFinishedOne() throws Exception {
        var owner = PostgreSQLTestContainer.createDatabase("team_projects_requests");
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json, counts_json,
                    completed_json)
                VALUES ('00000000-0000-4000-8000-000097980801', 'ERASING', now(), now() + interval '1 day', 0,
                    '{"team_item_version":{"rows":[]},"captured_work":{"rows":[]},"result":{"rows":[]}}',
                    '{"project_team_member":1,"result":3}', '{"team_snapshot":{"count":1},"result":{"count":3}}'),
                    ('00000000-0000-4000-8000-000097980802', 'COMPLETE', now(), now() + interval '1 day', 0, NULL,
                    '{"project_team_member":1}', '{"project_team_member":{"count":1}}');
                """);

        update(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));

        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT concat_ws(' ', state, selections_json, counts_json, completed_json)"
                                + " FROM person_data_request ORDER BY id"))
                .containsExactly(
                        "ERASING {\"result\": {\"rows\": []}} {\"result\": 3} {\"result\": {\"count\": 3}}",
                        "COMPLETE {\"project_team_member\":1} {\"project_team_member\":{\"count\":1}}");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT relname FROM pg_class WHERE relnamespace = 'public'::regnamespace
                    AND relname ~ '^(project_team|team_(item|snapshot|element|thread|message|result|join_block))'
                UNION ALL SELECT proname FROM pg_proc WHERE pronamespace = 'public'::regnamespace
                    AND prosrc ~ 'project_team|team_(item|snapshot|element|thread|message|result|join_block)'
                """))
                .as("no table and no function names a team project")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSerializeVersionDeletionWithDeletionOfAnotherSourceOrTheReview(boolean deleteReview) throws Exception {
        var db = PostgreSQLTestContainer.createDatabase("board_feedback_delete_" + deleteReview);
        PracticeMigrationFixture.upgradeBefore(db, "prod", "-feat-convert-practice-scripts.xml");
        PracticeMigrationFixture.execute(db, script("seed"));
        PostgreSQLTestContainer.applyDatabaseRoles("board_feedback_delete_" + deleteReview);
        var owner = PostgreSQLTestContainer.asOwner(db);
        update(owner, liquibase -> liquibase.update(new Contexts("prod")));
        PracticeMigrationFixture.execute(db, """
                INSERT INTO review(id, workspace_id, item_id, item_kind, kind, origin, version_kind, audience,
                    status, ordered_at, requested_by_id)
                    VALUES ('00000000-0000-4000-8000-000097981000', 979800, 979804, 'design.board', 'ITEM',
                        'REQUEST', 'SUBMITTED_VERSION', 'BOARD', 'QUEUED', now(), 979801);
                INSERT INTO board_feedback(id, workspace_id, board_id, review_id, request_id, body, created_at)
                    VALUES ('00000000-0000-4000-8000-000097981001', 979800, 979804,
                        '00000000-0000-4000-8000-000097981000', gen_random_uuid(), 'Feedback', now());
                INSERT INTO board_feedback_source(feedback_id, ordinal, workspace_id, version_id, cited)
                    VALUES ('00000000-0000-4000-8000-000097981001', 0, 979800,
                        '00000000-0000-4000-8000-000097980024', false),
                        ('00000000-0000-4000-8000-000097981001', 1, 979800,
                        '00000000-0000-4000-8000-000097980025', false);
                """);
        try (var first = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var second = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password())) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            var firstJdbc = new JdbcTemplate(new SingleConnectionDataSource(first, true));
            var secondJdbc = new JdbcTemplate(new SingleConnectionDataSource(second, true));
            firstJdbc.execute("SET LOCAL statement_timeout = '15s'");
            secondJdbc.execute("SET LOCAL statement_timeout = '15s'");
            var secondPid = secondJdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
            firstJdbc.execute("SELECT pg_advisory_xact_lock(hashtextextended('board-feedback:979800', 0))");
            var deleting = CompletableFuture.runAsync(() -> {
                secondJdbc.update("DELETE FROM captured_version WHERE id = '00000000-0000-4000-8000-000097980025'");
                secondJdbc.execute("COMMIT");
            });
            try {
                await().atMost(Duration.ofSeconds(10))
                        .until(() -> Boolean.TRUE.equals(firstJdbc.queryForObject(
                                "SELECT pg_backend_pid() = ANY(pg_blocking_pids(?))", Boolean.class, secondPid)));
                firstJdbc.update(
                        deleteReview
                                ? "DELETE FROM review WHERE id = '00000000-0000-4000-8000-000097981000'"
                                : "DELETE FROM captured_version WHERE id = '00000000-0000-4000-8000-000097980024'");
                first.commit();
            } finally {
                first.rollback();
                deleting.get(20, TimeUnit.SECONDS);
            }
        }
        assertThat(PracticeMigrationFixture.column(db, "SELECT id FROM board_feedback WHERE workspace_id = 979800"))
                .isEmpty();
    }

    private interface Update {
        void run(Liquibase liquibase) throws LiquibaseException;
    }

    /** Opens the connection only for the update: an open transaction of another one stops an index that is built concurrently. */
    private static void update(TestDatabase owner, Update update) throws Exception {
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            update.run(liquibase);
        }
    }

    private static String script(String step) throws Exception {
        try (var input = Objects.requireNonNull(TeamProjectsRemovalMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/team-projects." + step + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
