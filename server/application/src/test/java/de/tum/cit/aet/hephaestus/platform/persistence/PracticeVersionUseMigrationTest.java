package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

@Tag("database")
class PracticeVersionUseMigrationTest {
    private static final String CHANGELOG = "-feat-practice-version-use.xml";

    /**
     * Two workspaces with a practice of the same slug. In the first, version 988102 differs only in its line notes,
     * 988103 is a proposal, 988104 has other criteria and 988105 the first ones again, but with an earlier time than
     * 988104. The practice 988012 is stopped, and 988013 is a draft with two versions.
     * The practice 988014 began as a draft, came into use on day 3 with its second version, and changed on day 4. An
     * erasure emptied the audit entry of its start. The state of 988012 and the feedback mode of 988011 changed alone.
     */
    private static final String SEED = """
            SET session_replication_role = replica;
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (988001, 'use-one', 'Use', 'use-one', 'ORG', 'ACTIVE'),
                   (988002, 'use-two', 'Use', 'use-two', 'ORG', 'ACTIVE');
            INSERT INTO practice(id, workspace_id, slug, kind, current_version_id, state, stopped_at)
            VALUES (988011, 988001, 'explain-why', 'scm.pull_request', 988105, 'ACTIVE', NULL),
                   (988012, 988001, 'stopped', 'scm.pull_request', 988111, 'STOPPED', now()),
                   (988013, 988001, 'draft', 'scm.pull_request', 988122, 'DRAFT', NULL),
                   (988014, 988001, 'was-draft', 'scm.pull_request', 988143, 'ACTIVE', NULL),
                   (988021, 988002, 'explain-why', 'scm.pull_request', 988202, 'ACTIVE', NULL);
            SET session_replication_role = DEFAULT;
            INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, tried, created_at)
            SELECT v.id, v.workspace_id, v.practice_id, v.number,
                jsonb '{"name":"Explain why","reviewOn":{"events":["scm.pull_request.updated"],"state":{}},
                    "appliesWhen":null,"about":"AUTHOR","reads":{"contract":"3.2.0",
                    "sources":[{"source":"scm.pull_request.core","need":"REQUIRED"}]},
                    "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,"scan":null,
                    "guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}'
                    || jsonb_build_object('criteria', v.criteria, 'lineNotes', v.line_notes), v.tried,
                timestamptz '2026-10-01 00:00:00Z' + v.day * interval '1 day'
            FROM (VALUES (988101, 988001, 988011, 1, 'The purpose.', false, false, 1),
                         (988102, 988001, 988011, 2, 'The purpose.', true, false, 2),
                         (988103, 988001, 988011, 3, 'The risk.', false, true, 3),
                         (988104, 988001, 988011, 4, 'The risk.', false, false, 6),
                         (988105, 988001, 988011, 5, 'The purpose.', false, false, 5),
                         (988111, 988001, 988012, 1, 'The purpose.', false, false, 2),
                         (988121, 988001, 988013, 1, 'The purpose.', false, false, 1),
                         (988122, 988001, 988013, 2, 'The risk.', false, false, 2),
                         (988141, 988001, 988014, 1, 'The purpose.', false, false, 1),
                         (988142, 988001, 988014, 2, 'The risk.', false, false, 2),
                         (988143, 988001, 988014, 3, 'The purpose.', false, false, 4),
                         (988201, 988002, 988021, 1, 'The risk.', false, false, 1),
                         (988202, 988002, 988021, 2, 'The purpose.', false, false, 4))
                AS v(id, workspace_id, practice_id, number, criteria, line_notes, tried, day)
            ORDER BY v.id;
            INSERT INTO config_audit_event(workspace_id, actor_kind, entity_type, entity_id, action, changed_keys,
                occurred_at)
            VALUES (988001, 'USER', 'PRACTICE_DEFINITION', '988014', 'UPDATED', '{versionId}', '2026-10-03 00:00:00Z'),
                   (988001, 'USER', 'PRACTICE_DEFINITION', '988014', 'UPDATED', '{feedbackMode,position,state}',
                       '2026-10-04 00:00:00Z'),
                   (988001, 'USER', 'PRACTICE_DEFINITION', '988012', 'UPDATED', '{state}', '2026-10-06 00:00:00Z'),
                   (988001, 'USER', 'PRACTICE_DEFINITION', '988011', 'UPDATED', '{feedbackMode}',
                       '2026-10-06 00:00:00Z');
            """;

    /** For each day, the version of each practice in use that counted: before by number, now by the order of the uses. */
    private static final String AT = """
            SELECT day || ' ' || p.id || ' ' || answer.id FROM generate_series(0, 8) AS day
            CROSS JOIN practice p CROSS JOIN LATERAL (%s) AS answer
            WHERE p.workspace_id IN (988001, 988002) AND p.state <> 'DRAFT' ORDER BY day, p.id
            """;

    private static final String AT_BEFORE = AT.formatted("""
            SELECT v.id FROM practice_version v WHERE v.practice_id = p.id AND NOT v.tried
              AND v.created_at <= timestamptz '2026-10-01 00:00:00Z' + day * interval '1 day'
            ORDER BY v.number DESC LIMIT 1""");
    private static final String AT_NOW = AT.formatted("""
            SELECT u.practice_version_id AS id FROM practice_version_use u WHERE u.practice_id = p.id
              AND u.used_at <= timestamptz '2026-10-01 00:00:00Z' + day * interval '1 day'
            ORDER BY u.id DESC LIMIT 1""");

    /** The first later version in use that asks something else, with its time. */
    private static final String CHANGED = """
            SELECT asked.id || ' ' || answer.id || ' ' || answer.at FROM practice_version asked
            JOIN practice p ON p.id = asked.practice_id AND p.state <> 'DRAFT' CROSS JOIN LATERAL (%s) AS answer
            WHERE asked.workspace_id IN (988001, 988002) AND NOT asked.tried ORDER BY asked.id
            """;

    private static final String CHANGED_BEFORE = CHANGED.formatted("""
            SELECT v.id, v.created_at AS at FROM practice_version v WHERE v.practice_id = p.id AND NOT v.tried
              AND v.number > asked.number AND v.meaning_key <> asked.meaning_key ORDER BY v.number LIMIT 1""");
    private static final String CHANGED_NOW = CHANGED.formatted("""
            SELECT v.id, u.used_at AS at FROM practice_version_use u
            JOIN practice_version v ON v.id = u.practice_version_id WHERE u.practice_id = p.id
              AND u.id > (SELECT min(own.id) FROM practice_version_use own WHERE own.practice_version_id = asked.id)
              AND v.meaning_key <> asked.meaning_key ORDER BY u.id LIMIT 1""");

    private static final String USES = """
            SELECT practice_id || ' ' || practice_version_id FROM practice_version_use
            WHERE workspace_id IN (988001, 988002) ORDER BY practice_id, id
            """;

    @Test
    void shouldKeepEachTimeBasedAnswerAndRecordEachLaterUse() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "version_use_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, SEED);
        var at = PracticeMigrationFixture.column(database, AT_BEFORE);
        var changed = PracticeMigrationFixture.column(database, CHANGED_BEFORE);
        assertThat(at)
                .contains("1 988011 988101", "3 988011 988102", "5 988011 988105", "6 988011 988105", "4 988021 988202")
                .noneMatch(row -> row != null && row.startsWith("0 "));
        assertThat(changed).hasSize(6);
        // Until its start, the draft counted for nobody.
        at.removeAll(List.of("1 988014 988141", "2 988014 988142"));
        changed.removeIf(row -> row != null && row.startsWith("988141 "));
        assertThat(changed).hasSize(5);

        // A stopped process can commit a change set before Liquibase records it, so a second run must also pass.
        try (var liquibase = liquibase(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        PracticeMigrationFixture.execute(
                database, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        // A draft that came into use in between keeps its one row, although no audit entry tells its start.
        PracticeMigrationFixture.execute(database, """
                UPDATE practice SET current_version_id = 988121 WHERE id = 988013;
                UPDATE practice SET state = 'ACTIVE' WHERE id = 988013;
                """);

        try (var liquibase = liquibase(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, AT_NOW)).isEqualTo(at);
            assertThat(PracticeMigrationFixture.column(database, CHANGED_NOW)).isEqualTo(changed);
            assertThat(PracticeMigrationFixture.column(database, USES))
                    .containsExactly(
                            "988011 988101",
                            "988011 988102",
                            "988011 988104",
                            "988011 988105",
                            "988012 988111",
                            "988013 988121",
                            "988014 988142",
                            "988014 988143",
                            "988021 988201",
                            "988021 988202");

            // Of the changes of a practice in use, only a new current version is a use.
            PracticeMigrationFixture.execute(database, """
                    UPDATE practice SET current_version_id = 988101 WHERE id = 988011;
                    UPDATE practice SET position = position + 1, current_version_id = 988101 WHERE id = 988011;
                    UPDATE practice SET state = 'ACTIVE', stopped_at = NULL WHERE id = 988012;
                    """);
            assertThat(PracticeMigrationFixture.column(database, USES))
                    .containsExactly(
                            "988011 988101",
                            "988011 988102",
                            "988011 988104",
                            "988011 988105",
                            "988011 988101",
                            "988012 988111",
                            "988013 988121",
                            "988014 988142",
                            "988014 988143",
                            "988021 988201",
                            "988021 988202");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE practice_version_use SET used_at = now() WHERE practice_id = 988011"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("uses of practice versions are immutable");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.execute(
                    database, "UPDATE practice SET current_version_id = 988105 WHERE id = 988011");
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT to_regclass('public.practice_version_use')::text"))
                    .containsOnlyNulls();
        }
    }

    private static Liquibase liquibase(TestDatabase database) throws Exception {
        var connection = DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
