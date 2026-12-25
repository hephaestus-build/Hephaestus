package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The stopped upgrade that drops the advice for one person. A row in one of its five tables stops it before it changes
 * anything. An open, a failed and a completed erasure lose the dropped stores' selections, counts and receipts and keep
 * their state and every other store, so the new server can continue the open one, resume the failed one and read the
 * completed one. The guidance of a team and the finished data export of another person stay.
 */
@Tag("database")
class PersonalAdviceRemovalMigrationTest {
    private static final String CHANGELOG = "-chore-mentor-personal-advice.xml";

    /** The queries in {@code .migration/personal-advice-removed.md}. */
    private static final String GUIDE_COUNT =
            "SELECT workspace_id, count(*) FROM practice_advice GROUP BY workspace_id";

    private static final String GUIDE_DELETE = "DELETE FROM practice_advice";

    /** One row in each of the tables that need a row of {@code practice_advice}. */
    private static final Map<String, String> DEPENDENT_ROWS = Map.of(
            "practice_advice_revision",
            "(id,workspace_id,person_account_id,advice_id,number,text,review_id,cited_count,source_count,written_at)"
                    + " VALUES(gen_random_uuid(),979801,979802,gen_random_uuid(),1,'text',gen_random_uuid(),1,1,now())",
            "practice_advice_source",
            "(id,workspace_id,person_account_id,revision_id,result_id,cited,ordinal)"
                    + " VALUES(gen_random_uuid(),979801,979802,gen_random_uuid(),gen_random_uuid(),true,0)",
            "practice_advice_receipt",
            "(advice_id,review_id,workspace_id,person_account_id,kind,content_digest,version,written_at)"
                    + " VALUES(gen_random_uuid(),gen_random_uuid(),979801,979802,'REVISE',sha256('text'),1,now())",
            "basis_advice_edge",
            "(basis_id,revision_id,workspace_id) VALUES(gen_random_uuid(),gen_random_uuid(),979801)");

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldStopAtAStoredRowAndOtherwiseRemoveOnlyThePersonalAdvice(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("personal_advice_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        String open = UUID.randomUUID().toString();
        String failed = UUID.randomUUID().toString();
        String complete = UUID.randomUUID().toString();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO person_data_request(id,state,created_at,expires_at,version,selections_json,counts_json,
                    completed_json)
                VALUES('%1$s','ERASING',now(),now() + interval '1 day',0,
                    '{"practice_advice":{"rows":[]},"practice_advice_revision":{"rows":[]},
                        "practice_advice_source":{"rows":[]},"practice_advice_receipt":{"rows":[]},
                        "team_advice_revision":{"rows":[]},"result":{"rows":[]},
                        "conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":979801}}]}}',
                    '{"practice_advice":0,"practice_advice_revision":0,"practice_advice_source":0,
                        "practice_advice_receipt":0,"team_advice_revision":2,"result":3}',
                    '{"practice_advice_receipt":{"count":0},"result":{"count":3}}'),
                      ('%2$s','FAILED',now(),now() + interval '1 day',0,
                    '{"practice_advice_source":{"rows":[]},"feedback":{"rows":[]}}',
                    '{"practice_advice_source":0,"feedback":1}','{"practice_advice_source":{"count":0}}'),
                      ('%3$s','COMPLETE',now(),now() + interval '1 day',0,NULL,
                    '{"practice_advice":0,"feedback":1}','{"practice_advice":{"count":0},"feedback":{"count":1}}');
                """.formatted(open, failed, complete));
        // Another person of the same workspace finished a data export after the open erasure began.
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO account(id,display_name) VALUES(979804,'Another person');
                INSERT INTO conversation(id,created_at,last_activity_at,account_id,workspace_id)
                VALUES(gen_random_uuid(),now(),now(),979804,979801);
                INSERT INTO account_export(account_id,status,expires_at,payload)
                VALUES(979804,'READY',now() + interval '1 day',convert_to('{}','UTF8'));
                """);
        for (var row : DEPENDENT_ROWS.entrySet()) {
            // The replica role skips the foreign keys, so the row stands alone and only its own table can stop the
            // upgrade.
            PracticeMigrationFixture.execute(
                    database, "SET session_replication_role = replica; INSERT INTO " + row.getKey() + row.getValue());
            assertStopsUnchanged(database, context);
            PracticeMigrationFixture.execute(database, "DELETE FROM " + row.getKey());
        }
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO practice_advice(id,workspace_id,person_account_id,practice_id,state,version,created_at)
                VALUES(gen_random_uuid(),979801,979802,979803,'CURRENT',0,now());
                """);
        assertStopsUnchanged(database, context);
        assertThat(PracticeMigrationFixture.column(database, GUIDE_COUNT)).containsExactly("979801");

        PracticeMigrationFixture.execute(database, GUIDE_DELETE);
        // A stopped process can commit a change set before Liquibase records it, so a second run must also pass.
        for (int run = 1; run <= 2; run++) {
            upgradeOnly(database, context);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT state || ' ' || COALESCE(selections_json::jsonb::text, '-') || ' ' || counts_json::jsonb
                        || ' ' || completed_json::jsonb
                    FROM person_data_request WHERE id IN ('%s','%s','%s') ORDER BY state
                    """.formatted(open, failed, complete)))
                    .as("each erasure keeps its state and every store but the four dropped ones")
                    .containsExactly(
                            "COMPLETE - {\"feedback\": 1} {\"feedback\": {\"count\": 1}}",
                            "ERASING {\"result\": {\"rows\": []}, \"team_advice_revision\": {\"rows\": []},"
                                    + " \"conversation_entry_tool_result_copy\":"
                                    + " {\"rows\": [{\"columns\": {\"workspace_id\": 979801}}]}}"
                                    + " {\"result\": 3, \"team_advice_revision\": 2} {\"result\": {\"count\": 3}}",
                            "FAILED {\"feedback\": {\"rows\": []}} {\"feedback\": 1} {}");
            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT status || ' ' || convert_from(payload, 'UTF8') FROM account_export"
                                    + " WHERE account_id = 979804"))
                    .as("the finished export of another person stays")
                    .containsExactly("READY {}");
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT relname FROM pg_class WHERE relnamespace = 'public'::regnamespace AND relkind = 'r'
                        AND (relname LIKE 'practice_advice%' OR relname LIKE '%advice_edge' OR relname = 'team_advice')
                    """))
                    .as("only the team's guidance stays")
                    .containsExactly("team_advice");
            if (run == 1) {
                PracticeMigrationFixture.execute(
                        database, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
            }
        }
    }

    private static void assertStopsUnchanged(TestDatabase database, String context) {
        var before = stored(database);
        assertThatThrownBy(() -> upgradeOnly(database, context))
                .hasStackTraceContaining("because a table of advice for one person has rows")
                .hasStackTraceContaining(GUIDE_COUNT)
                .hasStackTraceContaining("Start the previous release again");
        assertThat(stored(database)).as("the stopped upgrade changed nothing").isEqualTo(before);
    }

    /** What the upgrade changes: the requests, the advice, and the history of changes. */
    private static List<String> stored(TestDatabase database) {
        return PracticeMigrationFixture.column(database, """
                SELECT 'request ' || to_jsonb(r)::text FROM person_data_request r
                UNION ALL SELECT 'advice ' || to_jsonb(a)::text FROM practice_advice a
                UNION ALL SELECT 'revision ' || to_jsonb(a)::text FROM practice_advice_revision a
                UNION ALL SELECT 'source ' || to_jsonb(a)::text FROM practice_advice_source a
                UNION ALL SELECT 'receipt ' || to_jsonb(a)::text FROM practice_advice_receipt a
                UNION ALL SELECT 'edge ' || to_jsonb(a)::text FROM basis_advice_edge a
                UNION ALL SELECT 'changesets ' || count(*) FROM databasechangelog
                ORDER BY 1
                """).stream()
                .map(String::valueOf)
                .toList();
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
