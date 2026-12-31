package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.ShippedWorkflows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The goals, the open reviews, the told feedback and the practices that the engine before the runtime left behind. */
@Tag("database")
class StoredWorkMigrationTest {
    private static final String CHANGELOG = "-feat-runtime.xml";
    private static final String CHANGED = "merges-only-after-approval";
    private static final String STOPPED = "links-the-change-to-its-issue";

    @Test
    void shouldKeepAGoalActiveOnlyWithTheWorkspaceOfItsLastSave() throws Exception {
        var database = stored("people");
        migrate(database);
        assertThat(column(database, "SELECT concat_ws('|', account_id, state, words) FROM learning_goal ORDER BY 1"))
                .containsExactly(
                        "9811|ENDED|Write smaller pull requests.",
                        "9812|ACTIVE|Ask earlier.",
                        "9813|ENDED|Read more tests.");
    }

    @Test
    void shouldDropTheOldGoalsOnlyWhileTheProfilesHoldEachOfThemUnchanged() throws Exception {
        var database = stored("people");
        PracticeMigrationFixture.upgradeBeforeChangeSet(database, "prod", "1798604671463-17");
        String goal = "'00000000-0000-4000-8000-000000009812'";
        String other = "'00000000-0000-4000-8000-000000009999'";
        String change = "UPDATE learning_goal SET %s = %s WHERE id = " + goal;
        for (var row : List.of(
                List.of("words", "'ask earlier.'", "'Ask earlier.'"),
                List.of("state", "'ENDED'", "'ACTIVE'"),
                List.of("started_by", "'MENTOR'", "'PERSON'"),
                List.of("account_id", "9818", "9812"),
                List.of("id", other, goal))) {
            execute(database, change.formatted(row.get(0), row.get(1)));
            assertThatThrownBy(() -> migrate(database))
                    .as(row.getFirst())
                    .hasStackTraceContaining("1 goals are not in the profiles as they were");
            assertThat(column(database, "SELECT count(*)::text FROM personal_goal"))
                    .as("old goals after a changed %s", row.getFirst())
                    .containsExactly("4");
            String changed = row.getFirst().equals("id") ? other : goal;
            execute(
                    database,
                    "UPDATE learning_goal SET %s = %s WHERE id = %s".formatted(row.get(0), row.get(2), changed));
        }

        migrate(database);

        assertThat(column(database, "SELECT to_regclass('public.personal_goal') IS NULL"))
                .containsExactly("t");
    }

    @Test
    void shouldEndAReviewThatWasOpenAtTheStopAndKeepTheReceiptOfItsCall() throws Exception {
        var database = stored("people", "results", "open-review");
        migrate(database);
        assertThat(column(database, """
                SELECT concat_ws('|', r.status, r.stop_reason, p.status, i.state, i.reason, u.call_state, u.pricing_state,
                    coalesce(u.cost_usd::text, 'no cost'))
                FROM review r JOIN review_practice p ON p.review_id = r.id JOIN review_item i ON i.review_id = r.id
                JOIN llm_usage_event u ON u.review_id = r.id WHERE r.id = '00000000-0000-4000-8000-0000000097e6'
                """))
                .containsExactly("CANCELLED|ENGINE_CHANGED|WITHHELD|WITHHELD|ENGINE_CHANGED|SETTLED|UNPRICED|no cost");
    }

    @Test
    void shouldTellNobodyAgainWhatTheyWereToldBefore() throws Exception {
        var database = stored("people", "results", "feedback");
        migrate(database);
        String send = "before:9872:00000000-0000-4000-8000-0000000097f5";
        assertThat(column(database, """
                SELECT concat_ws('|', right(problem_id::text, 2), person, place, state, coalesce(receipt, held), reason,
                    CASE WHEN owes THEN 'owes' END, CASE WHEN unsure THEN 'unsure' END)
                FROM feedback_plan ORDER BY item_id, problem_id, person, place DESC
                """))
                .containsExactly(
                        "b1|9812|WORK|SAID|native-f2",
                        "b1|9812|PRIVATE|CLOSED|told on the work",
                        "b2|9812|WORK|CLOSED|told in private",
                        "b2|9812|PRIVATE|SAID|00000000-0000-4000-8000-0000000097f3",
                        "b7|9812|WORK|PLANNED",
                        "b7|9812|PRIVATE|PLANNED",
                        "b8|9812|WORK|SAYING|" + send + "|unsure",
                        "b8|9812|PRIVATE|CLOSED|told on the work",
                        "b9|9812|WORK|SAID|native-f7|owes",
                        "b9|9812|PRIVATE|CLOSED|told on the work",
                        // Only an active account has a Mentor, a deleted one is told nothing, and only the author is
                        // told on the work.
                        "ba|tool:9815|WORK|SAID|native-fa",
                        "bb|tool:9816|WORK|CLOSED|told in private",
                        "bd|9812|PRIVATE|CLOSED|told on the work");
        assertThat(column(database, """
                SELECT concat_ws('|', right(problem_id::text, 2), state, revision, CASE WHEN serious THEN 'serious' END, places::text)
                FROM feedback_plan_problem WHERE item_id IN (9871, 9872) ORDER BY problem_id
                """))
                .containsExactly(
                        "b1|REPAIRED|r3|serious|{}",
                        "b2|REPAIRED|r3|{}",
                        "b7|OPEN|r1|serious|{4::src/a.ts}",
                        "b8|OPEN|r1|{8:9:src/a.ts}",
                        "b9|WITHDRAWN|r2|{9::src/a.ts}");
        // A person who looks at the work can settle the send that nobody could prove.
        assertThat(
                        column(
                                database,
                                "SELECT concat_ws('|', intent_key, by_session, state, covers::text, parts::text) FROM send_intent"))
                .containsExactly(send + "|work:9872|UNCERTAIN|{00000000-0000-4000-8000-0000000097b8|9812|work}|{\"\"}");
    }

    @Test
    void shouldGiveOnlyAnUnchangedShippedPackageTheReleasedOne() throws Exception {
        var database = stored("people");
        seedPractices(database);
        // The upgrade adds the column for the released package.
        String originals = "SELECT (to_jsonb(w) - 'runtime_package')::text FROM workflow_version w"
                + " WHERE to_jsonb(w)->>'runtime_package' IS NULL ORDER BY id";
        var before = column(database, originals);
        // The earlier schema requires the key, and no practice has it after the upgrade.
        String withScan =
                "SELECT count(*)::text FROM practice_version WHERE workspace_id = 9803 AND jsonb_exists(definition, 'scan')";
        assertThat(column(database, withScan)).containsExactly("6");

        migrate(database);

        assertThat(column(database, withScan)).containsExactly("0");
        assertThat(column(database, originals)).isEqualTo(before);
        assertThat(column(database, """
                SELECT concat_ws('|', h.workflow_key, coalesce(w.runtime_package->>'convertedFrom', w.workflow_key), h.active_blocked_reason,
                    h.conversion_refusals::text)
                FROM workflow_head h LEFT JOIN workflow_version w ON w.id = h.active_version_id
                WHERE h.workspace_id = 9803 ORDER BY h.workflow_key
                """))
                .containsExactly(
                        "default|default|{}",
                        STOPPED + "|9843|{}",
                        CHANGED + "|9841|{}",
                        "our-own-check|READ_ONLY|{\"9842\": \"NO_EQUIVALENT\"}");
        // A practice with a script of its own never ran the default package.
        assertThat(column(database, """
                SELECT concat_ws('|', v.definition->>'script', v.workflow_version_id IS NULL,
                    (SELECT count(*) FROM workflow_head h WHERE h.workspace_id = 9804 AND h.active_version_id IS NOT NULL))
                FROM practice p JOIN practice_version v ON v.id = p.current_version_id WHERE p.workspace_id = 9804
                """)).containsExactly("return 1;|t|0");
        // Each practice runs exactly one package, except the one whose package has no successor. A stopped one stays
        // stopped.
        // Each unchanged copy has the package of its base again, so its page offers no update that nobody made.
        assertThat(column(database, """
                SELECT concat_ws('|', p.slug, p.state, v.number, w.workflow_key, w.runtime_package IS NOT NULL,
                    (SELECT count(*) FROM workflow_head h JOIN workflow_version a ON a.id = h.active_version_id
                        WHERE h.workspace_id = p.workspace_id AND h.workflow_key = coalesce(w.workflow_key, 'default')
                            AND a.runtime_package IS NOT NULL AND (w.id IS NULL OR w.id = a.id)),
                    p.catalog_base #> '{workflow,files}' = w.files)
                FROM practice p JOIN practice_version v ON v.id = p.current_version_id
                LEFT JOIN workflow_version w ON w.id = v.workflow_version_id WHERE p.workspace_id = 9803 ORDER BY p.id
                """))
                .containsExactly(
                        "shipped|ACTIVE|4|" + CHANGED + "|t|1|t",
                        "own|ACTIVE|1|our-own-check|f|0",
                        "default|ACTIVE|1|f|1",
                        "stopped|STOPPED|2|" + STOPPED + "|t|1|t");
        // An earlier result keeps its question, so the new version keeps the key that results compare.
        assertThat(column(database, """
                SELECT (v.meaning_key = o.meaning_key AND v.definition = o.definition)::text FROM practice p
                JOIN practice_version v ON v.id = p.current_version_id
                JOIN practice_version o ON o.practice_id = p.id AND o.number = 1 WHERE p.id IN (9861, 9864)
                """)).containsExactly("true", "true");
        // The untouched proposal moves with its practice. One with a package of its own, or a published one, stays.
        assertThat(column(database, """
                SELECT concat_ws('|', v.id, w.runtime_package IS NOT NULL) FROM practice_version v
                JOIN workflow_version w ON w.id = v.workflow_version_id WHERE v.practice_id = 9861 AND v.tried ORDER BY v.id
                """)).containsExactly("9876|t", "9877|f");
        assertThat(column(
                        database,
                        "SELECT definition #>> '{workflow,files,workflow.ts}' FROM catalog_entry WHERE slug = '"
                                + CHANGED + "'"))
                .containsExactly(
                        Objects.requireNonNull(ShippedWorkflows.bundled().get(CHANGED))
                                .get("workflow.ts"));
    }

    /** PostgreSQL checks no function body at a drop, so a purge or an account merge would find the missing table later. */
    @Test
    void shouldLeaveNoFunctionThatNamesATableOfTheEarlierEngine() throws Exception {
        var database = stored("people");
        String gone = """
                conversation|conversation_turn|conversation_entry|personal_goal|mentor_check_in|review_job|review_step|review_attempt_input|\
                person_evidence_copy|agent_run|agent_sandbox|attempt_public_key|mentor_request|mentor_event|mentor_attempt|\
                mentor_attempt_basis|mentor_attempt_basis_edge|mentor_board_owner""";
        String naming = "SELECT proname::text FROM pg_proc WHERE pronamespace IN ('public'::regnamespace,"
                + " 'lifecycle_private'::regnamespace) AND prosrc ~* '\\m(from|join|into|update|table)\\s+(only\\s+)?(public\\.)?("
                + gone + ")\\M' ORDER BY 1";
        assertThat(column(database, naming)).contains("person_row_sweep");

        migrate(database);

        assertThat(column(database, naming)).isEmpty();
        assertThat(column(
                        database,
                        "SELECT relname::text FROM pg_class WHERE relkind = 'r' AND relname ~ '^(" + gone + ")$'"))
                .isEmpty();
        // A name before a bracket is a call, or a table with its columns.
        assertThat(column(database, """
                SELECT DISTINCT p.proname || ' names ' || called[1] FROM pg_proc p,
                    regexp_matches(p.prosrc, '\\mpublic\\.(\\w+)\\s*\\(', 'g') called
                WHERE p.pronamespace IN ('public'::regnamespace, 'lifecycle_private'::regnamespace)
                    AND to_regclass('public.' || called[1]) IS NULL
                    AND NOT EXISTS (SELECT FROM pg_proc q
                        WHERE q.pronamespace = 'public'::regnamespace AND q.proname = called[1])
                """)).isEmpty();
    }

    /** A dropped table fires no delete trigger, so the change set itself ends the exports that hold the messages. */
    @Test
    void shouldExpireTheReadyExportOfAPersonWhoseMessagesTheUpgradeRemoves() throws Exception {
        var database = stored("people");
        execute(database, """
                SET session_replication_role = replica;
                INSERT INTO account (id, display_name, status) VALUES
                    (9821, 'Invented Ida', 'ACTIVE'), (9822, 'Invented Jo', 'ACTIVE');
                INSERT INTO conversation (id, workspace_id, account_id, created_at, last_activity_at)
                SELECT ('00000000-0000-4000-8000-00000000' || a)::uuid, 9801, a, now(), now() FROM unnest(ARRAY[9821, 9822]) a;
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text, created_at, redacted_at)
                VALUES ('00000000-0000-4000-8000-0000000198e1', 9801, '00000000-0000-4000-8000-000000009821', 9821, 1, 'USER', 'APP',
                        'Invented words.', now(), NULL),
                    ('00000000-0000-4000-8000-0000000198e2', 9801, '00000000-0000-4000-8000-000000009822', 9822, 1, 'USER', 'APP',
                        '', now(), now());
                INSERT INTO account_export (id, account_id, status, completed_at, expires_at, payload)
                SELECT a, a, 'READY', now(), now() + interval '48 hours', '\\x01' FROM unnest(ARRAY[9821, 9822]) a;
                RESET session_replication_role;
                """);

        migrate(database);

        assertThat(column(database, """
                SELECT concat_ws('|', account_id, status, payload IS NULL) FROM account_export
                WHERE account_id IN (9821, 9822) ORDER BY account_id
                """)).containsExactly("9821|EXPIRED|t", "9822|READY|f");
    }

    /**
     * The upgrade deletes the earlier conversations and the step details of earlier reviews. The place of a sent Slack
     * answer stays, so that an erasure can still delete the answer in Slack. The accounting of a call keeps its source.
     */
    @Test
    void shouldLeaveNoWordOfAnEarlierConversationAndOnlyThePlacesOfItsAnswersAndItsCosts() throws Exception {
        var database = stored("people", "results", "open-review", "conversation");
        assertThat(column(database, naming("words 98979898")))
                .containsExactlyInAnyOrder("conversation_entry", "conversation_turn", "review_job", "review_step");
        assertThat(column(database, naming("98979898")))
                .containsExactlyInAnyOrder(
                        "agent_action",
                        "agent_run",
                        "conversation",
                        "conversation_entry",
                        "conversation_turn",
                        "llm_usage_event",
                        "mentor_check_in",
                        "review_job",
                        "review_step");

        migrate(database);

        assertThat(column(database, naming("words 98979898"))).isEmpty();
        assertThat(column(database, naming("98979898")))
                .containsExactlyInAnyOrder("agent_action", "feedback_copy_location", "llm_usage_event");
        assertThat(column(database, """
                SELECT concat_ws('|', person_account_id, locator) FROM feedback_copy_location WHERE locator LIKE '%98979898%'
                """))
                .containsExactly("9811|slack:T98979898/D98979898/103.1?question=00000000-0000-4000-8000-0d1098979898");
        assertThat(column(database, """
                SELECT source_id::text FROM llm_usage_event WHERE source_type = 'CONVERSATION_TURN'
                """)).containsExactly("00000000-0000-4000-8000-0c0098979898");
        assertThat(column(database, "SELECT words FROM learning_goal WHERE account_id = 9811"))
                .containsExactly("Write smaller pull requests.");
    }

    /** Each table with a row that holds the text, in every schema that is not PostgreSQL's own. */
    private static String naming(String text) {
        return """
                SELECT CASE n.nspname WHEN 'public' THEN '' ELSE n.nspname || '.' END || c.relname
                FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE c.relkind = 'r' AND n.nspname NOT IN ('information_schema', 'pg_catalog', 'pg_toast')
                    AND (xpath('/row/n/text()', query_to_xml(format(
                        'SELECT count(*) AS n FROM %%I.%%I t WHERE t::text LIKE ''%%%%%s%%%%''', n.nspname, c.relname),
                        false, true, '')))[1]::text <> '0'
                ORDER BY 1
                """.formatted(text);
    }

    /** A build reads the old messages and publishes in one transaction, so the change set waits for it before it expires. */
    @Test
    void shouldExpireAnExportThatABuildPublishesWhileTheUpgradeWaits() throws Exception {
        var database = stored("people");
        execute(database, """
                SET session_replication_role = replica;
                INSERT INTO account (id, display_name, status) VALUES
                    (9821, 'Invented Ida', 'ACTIVE'), (9822, 'Invented Jo', 'ACTIVE');
                INSERT INTO conversation (id, workspace_id, account_id, created_at, last_activity_at)
                SELECT ('00000000-0000-4000-8000-00000000' || a)::uuid, 9801, a, now(), now() FROM unnest(ARRAY[9821, 9822]) a;
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text, created_at)
                SELECT ('00000000-0000-4000-8000-00000001' || a)::uuid, 9801, ('00000000-0000-4000-8000-00000000' || a)::uuid, a, 1,
                    'USER', 'APP', 'Invented words.', now() FROM unnest(ARRAY[9821, 9822]) a;
                INSERT INTO account_export (id, account_id, status) SELECT a, a, 'PENDING' FROM unnest(ARRAY[9821, 9822]) a;
                RESET session_replication_role;
                """);
        PracticeMigrationFixture.upgradeBeforeChangeSet(database, "prod", "1798604671463-17");

        try (var build = PracticeMigrationFixture.dataSource(database).getConnection();
                var statement = build.createStatement();
                var fence = build.prepareStatement(ReadyExportFence.LOCK)) {
            build.setAutoCommit(false);
            fence.setLong(1, 9821);
            fence.execute();
            statement.execute("""
                    UPDATE account_export SET status = 'READY', completed_at = now(), expires_at = now() + interval '48 hours',
                        payload = (SELECT convert_to(text, 'UTF8') FROM conversation_entry WHERE account_id = 9821)
                    WHERE id = 9821
                    """);
            var upgrade = CompletableFuture.runAsync(() -> migrate(database));
            await().atMost(Duration.ofSeconds(30))
                    .until(() -> column(database, """
                            SELECT 'waits' FROM pg_locks WHERE NOT granted AND relation = to_regclass('conversation_entry')
                                AND database = (SELECT oid FROM pg_database WHERE datname = current_database())
                            """).contains("waits"));
            build.commit();
            upgrade.join();
        }

        assertThat(column(database, """
                SELECT concat_ws('|', account_id, status, payload IS NULL) FROM account_export
                WHERE account_id IN (9821, 9822) ORDER BY account_id
                """)).containsExactly("9821|EXPIRED|t", "9822|PENDING|t");
    }

    /** Erasure requests and exports that are open at the upgrade meet filled tables that no code named any more. */
    @Test
    void shouldLeaveNothingOfTheBoardQueueAndKeepOpenErasuresAndExportsUsable() throws Exception {
        var database = stored("people", "results", "open-review", "board-queue");
        execute(database, """
                SET session_replication_role = replica;
                INSERT INTO person_data_request (id, state, scope_json, selections_json, counts_json, completed_json, created_at,
                    expires_at, version)
                SELECT gen_random_uuid(), state, '{"accountId":9811}',
                    '{"conversation_entry":{"rows":[]},"mentor_check_in":{"rows":[]},"review_job":{"rows":[]},"feedback":{"rows":[]}}',
                    '{"conversation_entry":2,"mentor_check_in":1,"review_job":1,"feedback":3}',
                    '{"conversation_entry":{"count":2,"completedAt":"2026-12-18T00:00:00Z"},
                      "feedback":{"count":3,"completedAt":"2026-12-18T00:00:00Z"}}',
                    now(), now() + interval '1 day', 1
                FROM unnest(ARRAY['PREVIEW', 'ERASING', 'FAILED', 'COMPLETE']) state;
                INSERT INTO account_export (id, account_id, status, completed_at, expires_at, payload) VALUES
                    (9811, 9811, 'READY', now(), now() + interval '48 hours', '\\x01'), (9812, 9812, 'PENDING', NULL, NULL, NULL);
                RESET session_replication_role;
                """);
        String tablesWithARow = """
                SELECT c.relname::text FROM pg_class c
                WHERE c.relnamespace = 'public'::regnamespace AND c.relkind = 'r'
                    AND (xpath('/row/n/text()', query_to_xml(format(
                        'SELECT count(*) AS n FROM public.%I t WHERE t::text LIKE ''%%98979897%%''', c.relname),
                        false, true, '')))[1]::text <> '0'
                ORDER BY 1
                """;
        assertThat(column(database, tablesWithARow))
                .containsExactlyInAnyOrder(
                        "agent_sandbox",
                        "attempt_public_key",
                        "mentor_attempt",
                        "mentor_attempt_basis",
                        "mentor_attempt_basis_edge",
                        "mentor_board_owner",
                        "mentor_event",
                        "mentor_request",
                        "person_evidence_copy",
                        "review_attempt_input");

        migrate(database);

        assertThat(column(database, tablesWithARow)).isEmpty();
        // An open request selects its rows again under the stores that exist now. The receipt of a completed one stays.
        assertThat(column(database, """
                SELECT concat_ws('|', state, (SELECT string_agg(k, ',' ORDER BY k) FROM jsonb_object_keys(selections_json::jsonb) k),
                    (SELECT string_agg(k, ',' ORDER BY k) FROM jsonb_object_keys(completed_json::jsonb) k))
                FROM person_data_request WHERE scope_json = '{"accountId":9811}' ORDER BY state
                """))
                .containsExactly(
                        "COMPLETE|conversation_entry,feedback,mentor_check_in,review_job|conversation_entry,feedback",
                        "ERASING|feedback|feedback",
                        "FAILED|feedback|feedback",
                        "PREVIEW|feedback|feedback");
        assertThat(column(database, """
                SELECT concat_ws('|', account_id, status, payload IS NULL) FROM account_export
                WHERE account_id IN (9811, 9812) ORDER BY account_id
                """)).containsExactly("9811|EXPIRED|t", "9812|PENDING|t");
    }

    /** The check of a review item runs at the commit, so only a write after the upgrade shows that it still works. */
    @Test
    void shouldStillCheckTheItemOfAReviewWhenAWriteAfterTheUpgradeCommits() throws Exception {
        var database = stored("people", "results");
        execute(database, """
                SET session_replication_role = replica;
                INSERT INTO item (id, workspace_id, kind, source_id, removed_at) VALUES (9872, 9801, 'scm.pull_request', 72, now());
                RESET session_replication_role;
                """);

        migrate(database);

        String itemsOfTheReview = "SELECT item_id::text FROM review_item"
                + " WHERE review_id = '00000000-0000-4000-8000-0000000097e6' AND detail = '{\"written\": true}'";
        execute(
                database,
                "UPDATE review_item SET detail = '{\"written\": true}'"
                        + " WHERE review_id = '00000000-0000-4000-8000-0000000097e6'");
        assertThat(column(database, itemsOfTheReview)).containsExactly("9871");
        assertThatThrownBy(() -> execute(database, """
                        INSERT INTO review_item (workspace_id, review_id, practice_id, item_id, item_version, item_kind)
                        VALUES (9801, '00000000-0000-4000-8000-0000000097e6', 9851, 9872, 'r9', 'scm.pull_request')
                        """)).hasStackTraceContaining("assignment is outside review scope");
    }

    /** A practice and its version name each other, so one transaction stores both. */
    private static void seedPractices(TestDatabase database) {
        var source = PracticeMigrationFixture.dataSource(database);
        new TransactionTemplate(new DataSourceTransactionManager(source))
                .executeWithoutResult(status -> seedPractices(new JdbcTemplate(source)));
    }

    private static void seedPractices(JdbcTemplate jdbc) {
        var json = JsonMapper.builder().build();
        var shipped = ShippedPractices.workflows();
        String workflow = """
                INSERT INTO workflow_version (id, workspace_id, workflow_key, version, digest, files, created_at)
                VALUES (?, 9803, ?, 1, ?, ?::jsonb, now())
                """;
        for (var stored : Map.of(9841, CHANGED, 9843, STOPPED).entrySet()) {
            var files = Objects.requireNonNull(shipped.get(stored.getValue()));
            jdbc.update(
                    workflow,
                    stored.getKey(),
                    stored.getValue(),
                    new FolderWorkflow(stored.getValue(), stored.getValue(), files).digest(),
                    json.writeValueAsString(files));
        }
        var own = Map.of("workflow.ts", "export default 'invented';\n");
        jdbc.update(
                workflow,
                9842,
                "our-own-check",
                new FolderWorkflow("our-own-check", "own", own).digest(),
                json.writeValueAsString(own));
        for (var copy : Map.of(9861, CHANGED, 9864, STOPPED).entrySet()) {
            String key = copy.getValue();
            String base = json.writeValueAsString(Map.of(
                    "workflow",
                    Map.of("key", key, "practiceKey", key, "files", Objects.requireNonNull(shipped.get(key)))));
            jdbc.update(
                    """
                    INSERT INTO practice (id, workspace_id, slug, kind, current_version_id, state, stopped_at, catalog_slug, catalog_base)
                    VALUES (?, 9803, ?, 'scm.pull_request', ?, ?, CASE WHEN ? THEN now() END, ?, ?::jsonb)
                    """,
                    copy.getKey(),
                    key.equals(STOPPED) ? "stopped" : "shipped",
                    copy.getKey() + 10,
                    key.equals(STOPPED) ? "STOPPED" : "ACTIVE",
                    key.equals(STOPPED),
                    key,
                    base);
            if (key.equals(CHANGED))
                jdbc.update(
                        "INSERT INTO catalog_entry (entry_type, slug, kind, definition, base)"
                                + " VALUES ('PRACTICE', ?, 'scm.pull_request', ?::jsonb, ?::jsonb)",
                        key,
                        base,
                        base);
        }
        jdbc.execute("""
                INSERT INTO practice (id, workspace_id, slug, kind, current_version_id, state) VALUES
                    (9862, 9803, 'own', 'scm.pull_request', 9872, 'ACTIVE'), (9863, 9803, 'default', 'scm.pull_request', 9873, 'ACTIVE');
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (9804, 'stored-script', 'Stored script', 'stored-script', 'ORG', 'ACTIVE');
                INSERT INTO practice (id, workspace_id, slug, kind, current_version_id, state)
                VALUES (9865, 9804, 'scripted', 'scm.pull_request', 9878, 'ACTIVE');
                INSERT INTO practice_version (id, workspace_id, practice_id, number, definition, workflow_version_id, workflow_practice_key, tried)
                SELECT v.id, CASE v.practice WHEN 9865 THEN 9804 ELSE 9803 END, v.practice, v.number, jsonb_build_object('name', 'Invented', 'criteria', v.criteria, 'about', 'AUTHOR',
                        'reviewOn', '{"state":{"state":["OPEN"]},"events":["scm.pull_request.opened"]}'::jsonb,
                        'reads', '{"sources":[{"need":"REQUIRED","source":"scm.pull-request.core"}]}'::jsonb,
                        'reviewedBy', '{"by":"HEPHAESTUS","limits":[],"humanReason":null}'::jsonb,
                        'guidance', '{"guide":null,"visual":null,"goingWell":null,"whyItMatters":null,"whatGoodLooksLike":null}'::jsonb,
                        'script', CASE v.practice WHEN 9865 THEN 'return 1;' END, 'scan', NULL, 'lineNotes', false, 'appliesWhen', NULL),
                    v.workflow, v.key, v.tried
                FROM (VALUES (9871, 9861, 1, 'Explain the purpose.', 9841, 'merges-only-after-approval', false),
                    (9872, 9862, 1, 'Explain the purpose.', 9842, 'own', false), (9873, 9863, 1, 'Explain the purpose.', NULL, NULL, false),
                    (9878, 9865, 1, 'Explain the purpose.', NULL, NULL, false),
                    (9874, 9864, 1, 'Explain the purpose.', 9843, 'links-the-change-to-its-issue', false),
                    (9876, 9861, 2, 'Explain the need.', 9841, 'merges-only-after-approval', true),
                    (9877, 9861, 3, 'Explain the risk.', 9842, 'merges-only-after-approval', true))
                    v(id, practice, number, criteria, workflow, key, tried);
                """);
    }

    /**
     * A write into a conversation that nothing confirmed can have reached Slack. An erasure waits for an administrator
     * then, but not for a copy that only the app showed.
     */
    @Test
    void shouldCallAnUnconfirmedCopyAbsentOnlyWhenItsTurnNeverLeftTheApp() throws Exception {
        var database = stored("people", "results", "feedback");
        execute(database, """
                BEGIN;
                SET LOCAL session_replication_role = replica;
                INSERT INTO conversation (id, workspace_id, account_id, created_at, last_activity_at)
                VALUES ('00000000-0000-4000-8000-000000009401', 9801, 9812, now(), now());
                INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                    available_at, start_within_seconds, created_at, started_at, ended_at, stop_reason)
                SELECT ('00000000-0000-4000-8000-00000000941' || n)::uuid, 9801, 'TURN', 'INTERACTIVE',
                    'conversation:00000000-0000-4000-8000-000000009401', 'ENDED', 1, 1, now(), 180, now(), now(), now(),
                    'COMPLETED'
                FROM generate_series(1, 2) n;
                INSERT INTO conversation_turn (id, workspace_id, conversation_id, account_id, request_id, status, surface,
                    attempt, run_id, started_at, created_at, finished_at)
                SELECT ('00000000-0000-4000-8000-00000000942' || n)::uuid, 9801, '00000000-0000-4000-8000-000000009401',
                    9812, 'app-' || n, 'DONE', 'APP', 1, ('00000000-0000-4000-8000-00000000941' || n)::uuid, now(),
                    now(), now()
                FROM generate_series(1, 2) n;
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                    turn_id, created_at, slack_ts)
                SELECT gen_random_uuid(), 9801, '00000000-0000-4000-8000-000000009401', 9812, n, 'ANSWER', 'APP',
                    'Answer', ('00000000-0000-4000-8000-00000000942' || n)::uuid, now(), CASE n WHEN 2 THEN '120.1' END
                FROM generate_series(1, 2) n;
                -- The third turn is gone, and the foreign key cleared its id.
                INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, chat_state, chat_write_key,
                    chat_write_started_at, conversation_turn_id)
                SELECT ('00000000-0000-4000-8000-00000000943' || n)::uuid, 9801, '00000000-0000-4000-8000-0000000097d3',
                    'CHAT_TURN', n, 'WRITE_STARTED', 'claim-' || n, now(),
                    CASE WHEN n < 3 THEN ('00000000-0000-4000-8000-00000000942' || n)::uuid END
                FROM generate_series(1, 3) n;
                COMMIT;
                """);

        migrate(database);

        assertThat(column(database, """
                SELECT concat_ws('|', position, chat_state, COALESCE(chat_readback, 'not confirmed'), chat_last_error)
                FROM feedback_copy WHERE feedback_id = '00000000-0000-4000-8000-0000000097d3' AND position > 0
                ORDER BY position
                """))
                .containsExactly(
                        "1|WRITE_STARTED|ABSENT|The upgrade left this write unconfirmed.",
                        "2|WRITE_STARTED|not confirmed|The upgrade left this write unconfirmed.",
                        "3|WRITE_STARTED|not confirmed|The upgrade left this write unconfirmed.");
    }

    private static TestDatabase stored(String... parts) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "stored_work_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        for (var part : parts) {
            execute(
                    database,
                    new ClassPathResource("db/stored-work/" + part + ".sql")
                            .getContentAsString(StandardCharsets.UTF_8));
        }
        return database;
    }

    /** As in an upgrade: the login that owns the schema is no superuser. */
    private static void migrate(TestDatabase database) {
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
    }
}
