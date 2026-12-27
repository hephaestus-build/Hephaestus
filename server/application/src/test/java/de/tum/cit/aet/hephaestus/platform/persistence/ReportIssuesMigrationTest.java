package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Each GitHub issue of a report, and each one that can exist, becomes one action that knows its place and its marker. */
@Tag("database")
class ReportIssuesMigrationTest {
    private static final String CHANGELOG = "-feat-one-action-per-issue-of-a-report.xml";
    private static final String REPORT = "00000000-0000-4000-8000-000000983301";
    private static final String OTHER = "00000000-0000-4000-8000-000000983302";
    private static final String THIRD = "00000000-0000-4000-8000-000000983303";
    private static final String ISSUES = """
            SELECT concat_ws(' ', idempotency_key, split_part(lane_key, ':', 2), wanted, state, seen,
                   (readback_ref::jsonb ->> 'repository') || COALESCE('#' || (readback_ref::jsonb ->> 'number'), ''),
                   payload ->> 'wish') FROM agent_action WHERE kind = 'FILE_ISSUE' ORDER BY idempotency_key""";
    /** The column comes from its own change set, which stays when the conversion stops. */
    private static final String STORED = """
            SELECT (to_jsonb(a) - 'announced_at')::text FROM agent_action a
            UNION ALL SELECT to_jsonb(f)::text FROM product_feedback_filing f
            UNION ALL SELECT to_jsonb(c)::text FROM product_feedback_cleanup c ORDER BY 1""";

    /** The conversion seed has the usual reports. These are the ones that it cannot have, or that a server would send. */
    @Test
    void shouldKeepWhatIsKnownOfAnIssueThatNoFilingNames() throws Exception {
        var database = before();
        publicRepository(database, "upgrade/public");
        String lost = publication(THIRD, "I_1");
        // A publication started its write before it stored the repository's id.
        filing(database, REPORT, privateIssue(16));
        action(database, """
                {"kind": "PUBLISH_REPORT", "lane_key": "file_issue:%1$s", "idempotency_key": "publish_report:%1$s:1769936400000",
                 "state": "EXECUTING", "write_started_at": "2026-02-01T10:00:00Z"}""".formatted(REPORT));
        // Two issues of an erased report from before 1.0 have the report's id as their marker.
        cleanup(database, OTHER, """
                {"repository": "upgrade/private", "repository_id": 1, "installation_id": 7, "issue_number": 45,
                 "issue_node_id": "I_45", "public_issue": false}""");
        cleanup(database, OTHER, """
                {"repository": "upgrade/public", "repository_id": 2, "installation_id": 7, "issue_number": 46,
                 "issue_node_id": "I_46", "public_issue": true}""");
        // A publication that only its repository's name is known of, and one whose report another record names.
        cleanup(database, lost, """
                {"repository": "upgrade/public", "public_issue": true}""");
        cleanup(database, publication(OTHER, "I_45"), """
                {"repository": "upgrade/public", "public_issue": true}""");
        cleanup(database, THIRD, """
                {"repository": "upgrade/private", "repository_id": 1, "installation_id": 7, "public_issue": false,
                 "manual_step": "UNFINISHED", "manual_since": "2026-02-01T10:00:00Z", "notified_at": "2026-02-01T10:01:00Z"}""");
        action(database, """
                {"kind": "EMAIL", "lane_key": "email", "idempotency_key": "email", "state": "ADMITTED"}""");
        String email = "SELECT (to_jsonb(a) - 'announced_at')::text FROM agent_action a WHERE kind = 'EMAIL'";
        var untouched = PracticeMigrationFixture.column(database, email);

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, ISSUES))
                .containsExactlyInAnyOrder(
                        "issue:%1$s %1$s PRESENT DONE PRESENT upgrade/private#16".formatted(REPORT),
                        "issue:%s %s PRESENT EXECUTING UNKNOWN upgrade/public PUBLISH"
                                .formatted(publication(REPORT, "I_16"), REPORT),
                        "issue:%1$s#45 %1$s GONE ADMITTED UNKNOWN upgrade/private#45 REMOVE".formatted(OTHER),
                        "issue:%s %s GONE ADMITTED UNKNOWN upgrade/public#46 REMOVE"
                                .formatted(earlierPublication(OTHER), OTHER),
                        // The first issue of that report can be another one, so it is searched for.
                        "issue:%1$s %1$s GONE ADMITTED NOTHING upgrade/private REMOVE".formatted(OTHER),
                        "issue:%s %s GONE ADMITTED NOTHING upgrade/public REMOVE"
                                .formatted(publication(OTHER, "I_45"), OTHER),
                        "issue:%1$s %1$s GONE ADMITTED NOTHING upgrade/public REMOVE".formatted(lost),
                        "issue:%1$s %1$s GONE UNCERTAIN UNKNOWN upgrade/private".formatted(THIRD));
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT bool_and(CASE wanted WHEN 'GONE' THEN subject_account_id IS NULL
                         AND lane_key = 'file_issue:' || split_part(lane_key, ':', 2) || ':' || substr(idempotency_key, 7)
                       ELSE subject_account_id = 983300 AND lane_key = 'file_issue:' || split_part(lane_key, ':', 2) END
                       AND delivery_key = 'task:v1:' || left(encode(sha256(convert_to('0' || chr(31) || idempotency_key,
                             'UTF8')), 'hex'), 40)
                       AND (announced_at IS NOT NULL) = (wanted = 'GONE' AND ended_at IS NOT NULL))
                FROM agent_action WHERE kind = 'FILE_ISSUE'""")).containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, email)).isEqualTo(untouched);
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT relname FROM pg_class WHERE relname = 'product_feedback_cleanup' OR relname LIKE 'issue_conversion%'
                UNION ALL SELECT proname FROM pg_proc WHERE proname LIKE 'issue_conversion%'
                UNION ALL SELECT attname FROM pg_attribute WHERE attrelid = 'product_feedback_filing'::regclass
                  AND NOT attisdropped AND attname SIMILAR TO '(predecessor|promotion)_%|issue_(number|node_id|url)'""")).isEmpty();
        assertThat(lifecycleTrigger(database)).containsExactly("O");
    }

    /** The marker is found again on GitHub by its text, so the SQL must derive the same one as {@code IssueRenderer}. */
    private static String publication(String report, String node) {
        return UUID.nameUUIDFromBytes((report + "-public-" + node).getBytes(StandardCharsets.UTF_8))
                .toString();
    }

    private static String earlierPublication(String report) {
        return UUID.nameUUIDFromBytes((report + "-public").getBytes(StandardCharsets.UTF_8))
                .toString();
    }

    @Test
    void shouldStopWhenARowBelongsToNoKnownIssue() throws Exception {
        var database = before();
        publicRepository(database, null);
        String publicRecord = """
                {"repository": "upgrade/public", "repository_id": 2, "installation_id": 7, "issue_number": %d,
                 "issue_node_id": "I_%1$d", "public_issue": true}""";

        cleanup(database, REPORT, publicRecord.formatted(46));
        cleanup(database, REPORT, publicRecord.formatted(47));
        assertStops(database, "Two issues of an erased report have the key issue:" + REPORT);

        cleanup(database, REPORT, publicRecord.formatted(46));
        PracticeMigrationFixture.execute(database, "DELETE FROM agent_action");
        assertStops(database, "The issue of an erased report waits without an action: ");

        filing(database, REPORT, privateIssue(16));
        publish(database, 1769936400000L, "\"state\": \"ADMITTED\"");
        publish(database, 1769936500000L, "\"state\": \"ADMITTED\"");
        assertStops(
                database,
                "More than one issue or waiting action of a report has the key issue:" + publication(REPORT, "I_16"));

        filing(database, REPORT, privateIssue(16));
        action(database, """
                {"kind": "TRANSFER_ISSUE", "lane_key": "file_issue:%1$s", "state": "ADMITTED",
                 "idempotency_key": "transfer_issue:%1$s:I_99:1769936400000", "payload": {"nodeId": "I_99"}}""".formatted(REPORT));
        assertStops(database, "A waiting action belongs to no issue of its report: transfer_issue:" + REPORT);

        filing(database, REPORT, privateIssue(16).replace("\"installation_id\": 7, ", ""));
        assertStops(database, "An issue that can exist names no repository: issue:" + REPORT);
    }

    /** An admin removed the public repository, and the server stopped while it commented the refusal of a command. */
    @Test
    void shouldKeepAPublicationWhoseRefusalStartedItsComment() throws Exception {
        var database = before();
        publicRepository(database, null);
        filing(database, REPORT, privateIssue(16));
        publish(database, 1769936400000L, "\"state\": \"EXECUTING\", \"write_started_at\": \"2026-02-01T10:00:00Z\"");

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, ISSUES))
                .containsExactlyInAnyOrder(
                        "issue:%1$s %1$s PRESENT DONE PRESENT upgrade/private#16".formatted(REPORT),
                        "issue:%s %s PRESENT EXECUTING UNKNOWN PUBLISH".formatted(publication(REPORT, "I_16"), REPORT));
    }

    /** The upgrade stops with this message and changes no row. The rows then make room for the next case. */
    private static void assertStops(TestDatabase database, String message) {
        var rows = PracticeMigrationFixture.column(database, STORED);
        assertThat(rows).isNotEmpty();

        // The outer exceptions quote the whole statement, with this message in it.
        assertThatThrownBy(() -> upgrade(database)).rootCause().hasMessageStartingWith("ERROR: " + message);

        assertThat(PracticeMigrationFixture.column(database, STORED)).isEqualTo(rows);
        assertThat(lifecycleTrigger(database)).containsExactly("O");
        PracticeMigrationFixture.execute(
                database,
                "DELETE FROM agent_action; DELETE FROM product_feedback_cleanup; DELETE FROM product_feedback");
    }

    @Test
    void shouldNameTheBackupInsteadOfARollback() throws Exception {
        var database = before();
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
        }
    }

    private record Refusal(String key, String message, String change) {}

    /** The database refuses a removal that forgets something, and each second or wrong announcement. */
    @Test
    void shouldLetARemovalKeepWhatItMustKnow() {
        var database = PostgreSQLTestContainer.createDatabase(name());
        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        PracticeMigrationFixture.execute(
                database, "INSERT INTO account (id, display_name) VALUES (983300, 'Report issues')");
        issue(database, "running", """
                "state": "EXECUTING", "write_started_at": "2026-02-01T10:00:00Z", "seen": "UNKNOWN", "readback_ref": "{}\"""");
        issue(database, "filed", """
                "state": "DONE", "stop_reason": "COMPLETED", "seen": "PRESENT", "readback_ref": "{}\"""");
        issue(database, "refused", """
                "state": "FAILED", "stop_reason": "REJECTED", "seen": "NOTHING\"""");
        issue(database, "removed", """
                "state": "DONE", "stop_reason": "COMPLETED", "seen": "GONE", "wanted": "GONE", "readback_ref": "{}\"""");
        issue(database, "removing", """
                "state": "ADMITTED", "seen": "UNKNOWN", "wanted": "GONE", "readback_ref": "{}\"""");
        String removal = """
                state = 'ADMITTED', stop_reason = NULL, ended_at = NULL, leased_until = NULL, write_started_at = NULL,
                attempts = 0, payload = '{}', subject_account_id = NULL, wanted = 'GONE', wanted_revision = 2,
                lane_key = lane_key || ':issue', expires_at = now() + interval '30 days',
                next_attempt_at = now() + interval '2 years'""";
        String unsafe = "a removal keeps the issue, the possible write and the running attempt, and no person";
        String announced = "only a removal that ended is announced, and once";
        for (var refused : List.of(
                new Refusal("running", unsafe, removal.replace("interval '2 years'", "interval '1 minute'")),
                new Refusal("running", unsafe, removal + ", seen = 'PRESENT'"),
                new Refusal("running", unsafe, removal + ", readback_ref = NULL"),
                new Refusal("running", unsafe, removal + ", readback_ref = '{\"number\": 1}'"),
                new Refusal("running", unsafe, removal + ", lease_epoch = 0"),
                new Refusal("filed", unsafe, removal.replace("subject_account_id = NULL, ", "")),
                new Refusal("filed", unsafe, removal.replace("lane_key || ':issue'", "'file_issue:another'")),
                new Refusal("filed", unsafe, removal.replace("now() + interval '30 days'", "NULL")),
                new Refusal("filed", unsafe, removal + ", idempotency_key = 'another'"),
                new Refusal("filed", unsafe, removal + ", seen = 'UNKNOWN'"),
                new Refusal("refused", unsafe, removal + ", readback_ref = '{}'"),
                new Refusal(
                        "filed",
                        "an action identity is immutable",
                        removal.replace("wanted_revision = 2", "updated_at = now()")),
                new Refusal(
                        "removed",
                        "this ended action takes no new revision",
                        removal.replace("lane_key = lane_key || ':issue', ", "")),
                new Refusal("removing", announced, "announced_at = now()"),
                new Refusal("filed", announced, "announced_at = now()"),
                new Refusal("removed", announced, "announced_at = now(), readback_ref = NULL"))) {
            assertThatThrownBy(() -> change(database, refused.key(), refused.change()))
                    .as("%s: %s", refused.key(), refused.change())
                    .rootCause()
                    .hasMessageStartingWith("ERROR: " + refused.message());
        }

        change(database, "running", removal);
        change(database, "filed", removal);
        change(database, "removed", "announced_at = now()");
        assertThatThrownBy(() -> change(database, "removed", "announced_at = NULL"))
                .rootCause()
                .hasMessageStartingWith("ERROR: " + announced);
    }

    /** The database refuses a new wish that forgets a possible write, or that another action or a removal gets. */
    @Test
    void shouldLetANewWishKeepWhatItMustKnow() {
        var database = PostgreSQLTestContainer.createDatabase(name());
        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        PracticeMigrationFixture.execute(
                database, "INSERT INTO account (id, display_name) VALUES (983300, 'Report issues')");
        issue(database, "running", """
                "state": "EXECUTING", "write_started_at": "2026-02-01T10:00:00Z", "seen": "UNKNOWN", "readback_ref": "{}\"""");
        issue(database, "waiting", """
                "state": "ADMITTED", "seen": "NOTHING\"""");
        issue(database, "removing", """
                "state": "ADMITTED", "seen": "UNKNOWN", "wanted": "GONE", "readback_ref": "{}\"""");
        issue(database, "filed", """
                "state": "DONE", "stop_reason": "COMPLETED", "seen": "PRESENT", "readback_ref": "{}\"""");
        String wish = """
                state = 'ADMITTED', leased_until = NULL, write_started_at = NULL, attempts = 0, wanted_revision = 2,
                payload = '{"wish": "MOVE"}', next_attempt_at = now() + interval '2 years'""";
        String unsafe = "a new wish keeps the issue, the possible write and the running attempt";
        for (var refused : List.of(
                new Refusal("running", unsafe, wish.replace("interval '2 years'", "interval '1 minute'")),
                new Refusal("running", unsafe, wish + ", seen = 'NOTHING'"),
                new Refusal("running", unsafe, wish + ", readback_ref = NULL"),
                new Refusal("running", unsafe, wish + ", lease_epoch = 0"),
                new Refusal("running", unsafe, wish + ", lane_key = 'file_issue:another'"),
                new Refusal("running", unsafe, wish + ", subject_account_id = NULL"),
                new Refusal("waiting", unsafe, wish + ", seen = 'UNKNOWN'"),
                new Refusal("removing", unsafe, wish),
                new Refusal(
                        "filed",
                        "this ended action takes no new revision",
                        wish + ", ended_at = NULL, stop_reason = NULL, readback_ref = NULL"),
                new Refusal(
                        "waiting",
                        "an action payload changes only to erase role-notice identities",
                        wish.replace("wanted_revision = 2", "updated_at = now()")))) {
            assertThatThrownBy(() -> change(database, refused.key(), refused.change()))
                    .as("%s: %s", refused.key(), refused.change())
                    .rootCause()
                    .hasMessageStartingWith("ERROR: " + refused.message());
        }

        change(database, "running", wish);
        change(database, "waiting", wish);
        change(database, "filed", wish + ", ended_at = NULL, stop_reason = NULL");
    }

    private static void change(TestDatabase database, String key, String change) {
        PracticeMigrationFixture.execute(
                database, "UPDATE agent_action SET " + change + " WHERE idempotency_key = 'issue:" + key + "'");
    }

    private static void issue(TestDatabase database, String key, String facts) {
        action(
                database,
                "{\"kind\": \"FILE_ISSUE\", \"lane_key\": \"file_issue:%1$s\", \"idempotency_key\": \"issue:%1$s\", "
                                .formatted(key)
                        + facts
                        + "}");
    }

    /**
     * The conversion seed runs on each release an upgrade can start from: the starting schema (v1.0.0-rc.31), a release on
     * each side of the conversion to one action per issue, and a release that already stores confirmed places.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "actions", "after"})
    void shouldGiveEachSeededIssueItsAction(String release) throws Exception {
        String name = name();
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = liquibase(connection)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            case "actions" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", "-refactor-report-issue-state.xml");
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, file("report-issues.seed.sql"));

        // The 26 December migration rebuilds #22 from the filing even after retention removed its action.
        if (!release.equals("after")) {
            PracticeMigrationFixture.execute(owner, """
                    UPDATE product_feedback_filing SET issue_open = CASE right(feedback_id::text, 2)
                        WHEN '01' THEN false WHEN '02' THEN NULL WHEN '04' THEN true END
                    WHERE right(feedback_id::text, 2) IN ('01', '02', '04')
                      AND feedback_id::text LIKE '00000000-0000-4000-8000-0000009832%'
                    """);
        }

        // The release seed includes open issues and writes with live leases. Add every state before hand-over.
        PracticeMigrationFixture.execute(owner, """
                WITH states AS (
                    SELECT gen_random_uuid() AS id, state, n FROM unnest(ARRAY[
                        'DRAFT_QUEUED', 'DRAFTING', 'DRAFT_WAITING', 'ANSWERED', 'HELD', 'QUEUED', 'SAVED'
                    ]) WITH ORDINALITY AS s(state, n)
                ), reports AS (
                    INSERT INTO product_feedback (id, account_id, kind, message, created_at, submission_minute)
                    SELECT id, 983200, 'BUG', state, now(), '2026-01-06T10:00:00Z'::timestamptz + n * interval '1 minute'
                      FROM states RETURNING id, message
                )
                INSERT INTO product_feedback_filing (feedback_id, state, allow_public, risk_latch, attempt,
                        next_attempt_at, input_tokens, output_tokens, created_at, updated_at, file_disclosed)
                SELECT id, message, true, false, 1, now(), 0, 0, now(), now(), true FROM reports
                """);

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, file("report-issues.expect.sql"));
        assertThat(lifecycleTrigger(owner)).containsExactly("O");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', state, count(*), count(issue_open))
                  FROM product_feedback_filing f JOIN product_feedback p ON f.feedback_id = p.id
                 WHERE p.account_id = 983200 GROUP BY state
                """))
                .containsExactlyInAnyOrder(
                        "DRAFT_QUEUED 1 0",
                        "DRAFTING 1 0",
                        "DRAFT_WAITING 1 0",
                        "ANSWERED 1 0",
                        "HELD 1 0",
                        "QUEUED 1 0",
                        "SAVED 1 0",
                        "STOPPED 2 0",
                        release.equals("after") ? "HANDED_OVER 11 8" : "HANDED_OVER 11 9");
        if (!release.equals("after")) {
            assertThat(PracticeMigrationFixture.column(owner, """
                    SELECT right(feedback_id::text, 2) || ' ' || state || ' ' || COALESCE(issue_open::text, 'null')
                    FROM product_feedback_filing
                    WHERE feedback_id::text BETWEEN '00000000-0000-4000-8000-000000983201'
                                              AND '00000000-0000-4000-8000-000000983204'
                    ORDER BY feedback_id
                    """))
                    .containsExactly(
                            "01 HANDED_OVER false",
                            "02 HANDED_OVER true",
                            "03 HANDED_OVER null",
                            "04 HANDED_OVER true");
        }
    }

    private static TestDatabase before() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(name());
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(
                database, "INSERT INTO account (id, display_name) VALUES (983300, 'Report issues')");
        return database;
    }

    private static String name() {
        return "report_issues_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static List<@Nullable String> lifecycleTrigger(TestDatabase database) {
        return PracticeMigrationFixture.column(
                database, "SELECT tgenabled FROM pg_trigger WHERE tgname = 'agent_action_lifecycle'");
    }

    private static void publicRepository(TestDatabase database, @Nullable String repository) {
        PracticeMigrationFixture.execute(database, """
                DELETE FROM product_feedback_destination;
                INSERT INTO product_feedback_destination (id, public_repository, daily_draft_limit, paused, notice_version, updated_at)
                VALUES (1, %s, 0, false, 1, now())""".formatted(repository == null ? "NULL" : "'" + repository + "'"));
    }

    private static String privateIssue(int number) {
        return """
                {"route": "PRIVATE", "repository": "upgrade/private", "repository_id": 1, "repository_node_id": "R_1",
                 "installation_id": 7, "issue_number": %d, "issue_node_id": "I_%1$d"}""".formatted(number);
    }

    private static void filing(TestDatabase database, String report, String facts) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO product_feedback (id, account_id, kind, message, created_at, submission_minute)
                VALUES ('%1$s', 983300, 'BUG', 'Report issues', '2026-01-05T10:00:00Z', '2026-01-05T10:00:00Z');
                INSERT INTO product_feedback_filing
                SELECT * FROM jsonb_populate_record(NULL::product_feedback_filing, jsonb_build_object(
                    'feedback_id', '%1$s', 'state', 'FILED', 'allow_public', true, 'risk_latch', false, 'attempt', 1,
                    'next_attempt_at', now(), 'input_tokens', 0, 'output_tokens', 0, 'created_at', '2026-01-05T10:00:00Z',
                    'updated_at', now(), 'file_disclosed', true, 'first_attempt_at', '2026-01-05T10:05:00Z') || '%2$s')
                """.formatted(report, facts));
    }

    /** The cleanup record of an issue, with the live action that works on it unless an admin has the step. */
    private static void cleanup(TestDatabase database, String marker, String facts) {
        String id = UUID.randomUUID().toString();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO product_feedback_cleanup
                SELECT * FROM jsonb_populate_record(NULL::product_feedback_cleanup, jsonb_build_object(
                    'id', '%s', 'marker', '%s', 'since', '2026-01-05T10:05:00Z', 'created_at', now()) || '%s')
                """.formatted(id, marker, facts));
        if (!facts.contains("manual_step")) {
            action(database, """
                    {"kind": "CLEANUP_ISSUE", "lane_key": "cleanup:%1$s", "idempotency_key": "cleanup:%1$s", "state": "ADMITTED",
                     "wanted": "GONE"}""".formatted(id));
        }
    }

    private static void publish(TestDatabase database, long requestedAt, String facts) {
        action(
                database,
                "{\"kind\": \"PUBLISH_REPORT\", \"lane_key\": \"file_issue:%1$s\", \"idempotency_key\": \"publish_report:%1$s:%2$d\", "
                                .formatted(REPORT, requestedAt)
                        + facts
                        + "}");
    }

    /** An action with these facts, which holds its lease for a year when it runs. */
    private static void action(TestDatabase database, String facts) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_action
                SELECT action.* FROM (SELECT '%s'::jsonb AS facts) AS stored
                CROSS JOIN LATERAL (SELECT stored.facts ->> 'state' AS state) AS told
                CROSS JOIN LATERAL jsonb_populate_record(NULL::agent_action, jsonb_build_object(
                    'id', gen_random_uuid(), 'delivery_key', 'v0:' || (stored.facts ->> 'idempotency_key'),
                    'subject_account_id', CASE WHEN stored.facts ->> 'kind' = 'FILE_ISSUE' THEN 983300 END,
                    'payload', CASE WHEN told.state IN ('ADMITTED', 'EXECUTING') THEN '{}'::jsonb END,
                    'ended_at', CASE WHEN told.state NOT IN ('ADMITTED', 'EXECUTING') THEN now() END,
                    'attempts', CASE WHEN told.state = 'ADMITTED' THEN 0 ELSE 1 END, 'max_attempts', 5, 'checks', 0,
                    'lease_epoch', CASE WHEN told.state = 'ADMITTED' THEN 0 ELSE 1 END,
                    'leased_until', CASE WHEN told.state = 'EXECUTING' THEN now() + interval '1 year' END,
                    'next_attempt_at', now(), 'created_at', now(), 'updated_at', now(), 'wanted', 'PRESENT', 'wanted_revision', 1,
                    'seen', CASE WHEN stored.facts ? 'write_started_at' THEN 'UNKNOWN' ELSE 'NOTHING' END) || stored.facts)
                    AS action
                """.formatted(facts));
    }

    private static void upgrade(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String file(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                ReportIssuesMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
