package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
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
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** The stored checks, problems and quotes of the last release become rows of the new tables. */
@Tag("database")
class ResultRowsMigrationTest {
    private static final String CHANGELOG = "-feat-runtime.xml";
    private static final String WAITS = "id='00000000-0000-4000-8000-000000981761'";
    private static final String UNDECIDED = "id='00000000-0000-4000-8000-000000981720'";
    private static final String LINES = "id='00000000-0000-4000-8000-000000981731'";
    private static final String OLD_REVIEW = "review_id='00000000-0000-4000-8000-000000981709'";
    private static final String LATER_REVIEW = "review_id='00000000-0000-4000-8000-000000981710'";
    private static final String TRIAL = "review_id='00000000-0000-4000-8000-000000981713'";
    private static final String RECEIPTS = "SELECT to_jsonb(c)::text FROM person_evidence_copy c ORDER BY id";
    /** The items, the people, the receipts, and whether the triggers of the items are on. */
    private static final String WHAT_THE_COPY_WRITES = """
            SELECT to_jsonb(m)::text AS stored FROM review_item m
            UNION ALL SELECT to_jsonb(i)::text FROM review_item_copied_identity i
            UNION ALL SELECT to_jsonb(c)::text FROM person_evidence_copy c
            UNION ALL SELECT tgname || ' ' || tgenabled::text FROM pg_trigger WHERE tgrelid = 'review_item'::regclass
            ORDER BY stored
            """;

    private static final UUID FROZEN = UUID.fromString("00000000-0000-4000-8000-000000981719");
    private static final UUID NAMES_THE_ERASED_PERSON = UUID.fromString("00000000-0000-4000-8000-000000981720");
    private static final String REQUEST = "00000000-0000-4000-8000-000000981796";
    private static final String JOB_OF_THE_LATER_REVIEW =
            "{\"review_job\": {\"rows\": [{\"columns\": {\"id\": \"00000000-0000-4000-8000-000000981772\"}}]}}";
    private static @Nullable TestDatabase stopped;
    private static @Nullable TestDatabase notStarted;

    @ParameterizedTest
    @ValueSource(strings = {"1.0.0-baseline", CHANGELOG})
    void shouldConvertTheRowsOfTheLastReleaseOnceNoThreadWaitsForThem(String release) throws Exception {
        var name = "result_rows_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        if (release.equals(CHANGELOG)) PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        else
            try (var liquibase = open(database)) {
                liquibase.update(release, new Contexts("prod"), new LabelExpression());
            }
        execute(database, script("seed"));
        assertThat(column(database, "SELECT count(*)::text FROM problem_lineage WHERE workspace_id=981700"))
                .containsExactly("4");
        execute(database, """
                INSERT INTO event_publication(id,listener_id,event_type,serialized_event,publication_date)
                VALUES('00000000-0000-4000-8000-000000981761',
                    'x.FeedbackThreadResolver.recorded(x.ProblemLineageRecorded)','x','{}',now())
                """);

        // As in an upgrade: the login that owns the schema is no superuser.
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try (var liquibase = open(PostgreSQLTestContainer.asOwner(database))) {
            assertThatThrownBy(() -> liquibase.update(new Contexts("prod")))
                    .hasStackTraceContaining("Feedback threads still wait for an answer");
            assertThat(column(database, "SELECT count(*)::text FROM problem_lineage WHERE workspace_id=981700"))
                    .as("the stop changed nothing")
                    .containsExactly("4");
            // Stands for the restored backup, whose earlier release finished the thread.
            execute(database, "UPDATE event_publication SET completion_date=now() WHERE " + WAITS);
            // The last release wrote neither row. Damaged data stops the upgrade and is not lost.
            damaged(database, "UPDATE review_check SET severity='MAJOR' WHERE " + UNDECIDED);
            assertThatThrownBy(() -> liquibase.update(new Contexts("prod")))
                    .hasStackTraceContaining(
                            "1 checks have a severity that none of their problems has. Restore the backup");
            damaged(database, "UPDATE review_check SET severity=NULL WHERE " + UNDECIDED);
            damaged(
                    database,
                    "UPDATE problem SET citations=replace(citations::text,': 7',': 99999999999')::jsonb WHERE "
                            + LINES);
            assertThatThrownBy(() -> liquibase.update(new Contexts("prod")))
                    .hasStackTraceContaining("1 quotes differ from their old place or digest");
            damaged(
                    database,
                    "UPDATE problem SET citations=replace(citations::text,': 99999999999',': 7')::jsonb WHERE "
                            + LINES);
            liquibase.update(new Contexts("prod"));
        }

        execute(database, script("expect"));
        assertThat(column(database, "SELECT id::text FROM event_publication WHERE " + WAITS))
                .isEmpty();
        // Each of them ended as REPLACED, also the one whose newer check is gone. The one that is left ended as
        // WORK_CHANGED, which CheckFreshness reads from the work.
        assertThat(column(
                        database,
                        "SELECT right(r.id::text,2) FROM review_check r JOIN review v ON v.id=r.review_id"
                                + " WHERE r.workspace_id=981700 AND " + CheckRepository.REPLACED + " ORDER BY r.id"))
                .containsExactly("19", "20", "21", "22", "24");
    }

    /** Each case has a database of its own, so without the check of the change set every one of them fails. */
    @ParameterizedTest
    @MethodSource("lostReceipts")
    void shouldKeepTheOldReceiptsWhenAReviewItemDoesNotKeepWhatTheySay(String fault, String refusal) throws Exception {
        var database = beforeTheDrop();
        damaged(database, fault);
        assertThat(column(database, RECEIPTS)).hasSize(5);
        var before = column(database, WHAT_THE_COPY_WRITES);

        assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining(refusal);

        assertThat(column(database, WHAT_THE_COPY_WRITES)).isEqualTo(before);
        assertThat(column(database, "SELECT to_regclass('public.conversion_moved') IS NULL"))
                .containsExactly("t");
    }

    /** The backup and the earlier release still know which old sandbox an erased person was in when the upgrade stops. */
    @Test
    void shouldKeepTheSandboxOfAnErasedReceiptUntilTheUpgradeThatStoppedGoesThrough() throws Exception {
        var database = beforeTheDrop();
        String receipt = "id='00000000-0000-4000-8000-000000981791'";
        String sandbox = "SELECT payload->>'sandboxId' FROM person_evidence_copy WHERE state='ERASED' AND " + receipt;
        damaged(
                database,
                "UPDATE person_evidence_copy SET workspace_id=981799, state='ERASED',"
                        + " payload='{\"sandboxId\": \"00000000-0000-4000-8000-000000981795\"}' WHERE " + receipt);

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining("1 receipts are in another workspace");
            assertThat(column(database, sandbox)).containsExactly("00000000-0000-4000-8000-000000981795");
        }

        damaged(database, "UPDATE person_evidence_copy SET workspace_id=981700 WHERE " + receipt);
        migrate(database);
        assertThat(column(database, "SELECT to_regclass('public.person_evidence_copy') IS NULL"))
                .containsExactly("t");
    }

    /**
     * An erasure can be open at the upgrade. The drop takes its frozen jobs, so before its next pass a check must stay
     * held by its own frozen row, or by the erased person whom the copy names.
     */
    @ParameterizedTest
    @ValueSource(strings = {"ERASING", "FAILED"})
    void shouldStillHoldTheResultsOfAnOpenErasureWhenItsJobsAreGone(String state) throws Exception {
        var database = beforeTheDrop();
        // The request froze the first check with its job. The second check only names the erased person.
        execute(database, """
                INSERT INTO identity_provider (type, server_url)
                SELECT 'GITHUB', 'https://github.com' WHERE NOT EXISTS (
                    SELECT FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com');
                INSERT INTO person_data_request (id, state, created_at, expires_at, version, counts_json, completed_json,
                    selections_json)
                VALUES ('00000000-0000-4000-8000-000000981796', '%s', now(), now() + interval '1 day', 1, '{}', '{}', '{
                    "check": {"rows": [{"columns": {"id": "%s", "workspace_id": 981700}}]},
                    "review_job": {"rows": [{"columns": {"id": "00000000-0000-4000-8000-000000981771"}}]},
                    "person_evidence_copy": {"rows": [{"columns": {"job_id": "00000000-0000-4000-8000-000000981771"}}]}}');
                INSERT INTO identity_restriction (id, provider_id, provider_user_key, provider_team_id, kind, active_request_id)
                SELECT gen_random_uuid(), id, 'named', '', 'ERASED', '00000000-0000-4000-8000-000000981796'
                FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com';
                """.formatted(state, FROZEN));

        migrate(database);

        var source = PracticeMigrationFixture.dataSource(database);
        var removals = new PersonRemovals(
                new JdbcTemplate(source), JsonMapper.builder().build(), new DataSourceTransactionManager(source));
        assertThat(removals.held(Removals.Held.CHECK, List.of(FROZEN, NAMES_THE_ERASED_PERSON)))
                .containsExactly(FROZEN);
        assertThat(column(database, """
                SELECT r.id::text FROM review_check r
                JOIN review_item_copied_identity c USING (workspace_id, review_id, practice_id, item_id)
                JOIN identity_provider p ON p.type = c.provider_type AND p.server_url = c.provider_origin
                WHERE person_identity_erased(p.id, c.subject, COALESCE(c.team_id, '')) ORDER BY r.id
                """)).containsExactly(FROZEN.toString(), NAMES_THE_ERASED_PERSON.toString());
    }

    /**
     * An admin asked for a review of somebody else's work, and nothing of the admin is copied. While their erasure is
     * open, only the frozen job withholds the check, and the upgrade drops the job.
     */
    @Test
    void shouldStopUntilAnErasureIsFinishedThatWithholdsAResultOnlyThroughItsJob() throws Exception {
        var database = withAnOpenErasure("ERASING", JOB_OF_THE_LATER_REVIEW);
        String changes = "SELECT id FROM databasechangelog ORDER BY orderexecuted";
        String stored = "SELECT to_jsonb(r)::text FROM person_data_request r"
                + " UNION ALL SELECT to_jsonb(j)::text FROM review_job j ORDER BY 1";
        var changesBefore = column(database, changes);
        var before = column(database, stored);

        assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining("(person_data_request: " + REQUEST + ")");

        assertThat(column(database, changes)).isEqualTo(changesBefore);
        assertThat(column(database, stored)).isEqualTo(before);

        // Stands for the restored backup, whose earlier release finished the erasure.
        execute(
                database,
                "UPDATE person_data_request SET state='COMPLETE', completed_at=now(), scope_json=NULL,"
                        + " selections_json=NULL WHERE id='" + REQUEST + "'");
        migrate(database);
        assertThat(column(database, "SELECT to_regclass('public.review_job') IS NULL"))
                .containsExactly("t");
        assertThat(column(database, "SELECT count(*)::text FROM review_check WHERE " + UNDECIDED))
                .containsExactly("1");
    }

    /** A job that the receipt says was copied, and a job with the id of the review of a migrated check. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"person_evidence_copy\": {\"rows\": [{\"columns\": {\"job_id\": \"00000000-0000-4000-8000-000000981779\"}}]}}",
                "{\"review_job\": {\"rows\": [{\"columns\": {\"id\": \"00000000-0000-4000-8000-000000981711\"}}]}}"
            })
    void shouldStopForAStoppedErasureThatFrozeACopiedOrAMigratedJob(String selections) throws Exception {
        var database = withAnOpenErasure("FAILED", selections);

        assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining("(person_data_request: " + REQUEST + ")");
    }

    @Test
    void shouldStopForACopiedJobWhoseIdTheReceiptWritesInCapitals() throws Exception {
        var database = withAnOpenErasure(
                "ERASING",
                "{\"review_job\": {\"rows\": [{\"columns\": {\"id\": \"00000000-0000-4000-8000-0000009817ab\"}}]}}");
        execute(database, """
                UPDATE person_evidence_copy
                SET payload = jsonb_set(payload, '{copiedJobs}', '["00000000-0000-4000-8000-0000009817AB"]')
                WHERE id = '00000000-0000-4000-8000-000000981791'
                """);

        assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining("(person_data_request: " + REQUEST + ")");
    }

    /** The server compares the id of a selected check exactly, so a selection in capitals withholds nothing. */
    @Test
    void shouldStopWhenTheErasureSelectedTheResultOnlyInCapitals() throws Exception {
        var database = withAnOpenErasure("ERASING", """
                {"review_job": {"rows": [{"columns": {"id": "00000000-0000-4000-8000-000000981772"}}]},
                 "check": {"rows": [{"columns": {"id": "00000000-0000-4000-8000-0000009817AB"}}]}}""");
        execute(database, """
                SET session_replication_role = 'replica';
                UPDATE review_check SET id = '00000000-0000-4000-8000-0000009817ab'
                WHERE id = '00000000-0000-4000-8000-000000981720';
                SET session_replication_role = 'origin';
                """);

        assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining("(person_data_request: " + REQUEST + ")");
    }

    /** The server reads the refusal of a review only of an item that was judged, and this one never was. */
    @Test
    void shouldStopAlsoWhenTheReceiptOfTheResultIsErased() throws Exception {
        var database = withAnOpenErasure("ERASING", JOB_OF_THE_LATER_REVIEW);
        execute(
                database,
                "UPDATE person_evidence_copy SET state='ERASED', payload='{}'"
                        + " WHERE job_id='00000000-0000-4000-8000-000000981772'");

        assertThatThrownBy(() -> migrate(database)).hasStackTraceContaining("(person_data_request: " + REQUEST + ")");
    }

    private static TestDatabase withAnOpenErasure(String state, String selections) throws Exception {
        var database = copyOf(rowsOfTheLastRelease());
        // One receipt of the later check is erased, which would withhold the check by itself.
        execute(database, """
                DELETE FROM person_evidence_copy WHERE id = '00000000-0000-4000-8000-000000981794';
                INSERT INTO account (id, display_name, status) VALUES (981708, 'Asked', 'DELETING');
                INSERT INTO membership (workspace_id, account_id, role) VALUES (981700, 981708, 'ADMIN');
                UPDATE review SET requested_by_id = 981708 WHERE id = '00000000-0000-4000-8000-000000981710';
                INSERT INTO person_data_request (id, state, created_at, expires_at, version, counts_json, completed_json,
                    selections_json)
                VALUES ('%s', '%s', now(), now() + interval '1 day', 1, '{}', '{}', '%s');
                """.formatted(REQUEST, state, selections));
        return database;
    }

    /** The check of review 9 is from before the evidence rules, and the one of review 10 is later. Trial 13 has none. */
    private static List<Arguments> lostReceipts() {
        String notKept = "1 review items do not keep";
        var notCopied = Stream.of(
                        copiedWrong(OLD_REVIEW, "detail - 'custody'"),
                        copiedWrong(OLD_REVIEW, set("complete", "false")),
                        copiedWrong(OLD_REVIEW, set("refused", "true")),
                        copiedWrong(OLD_REVIEW, set("repositoryIds", "[]")),
                        copiedWrong(OLD_REVIEW, "detail #- '{custody,sourceJobIds,0}'"),
                        copiedWrong(OLD_REVIEW, "detail #- '{custody,sourceJobIds,1}'"),
                        personCopiedWrong(OLD_REVIEW, "writer", "NEW.subject := 'lost'"),
                        personCopiedWrong(OLD_REVIEW, "named", "NEW.only_named := true"),
                        personCopiedWrong(OLD_REVIEW, "writer", "NEW.only_named := true"),
                        // One receipt says no and one says yes, so the item says yes.
                        personCopiedWrong(OLD_REVIEW, "both", "NEW.made_change := false"),
                        personCopiedWrong(OLD_REVIEW, "named", "NEW.made_change := NULL"),
                        // Nobody said it of the writer.
                        personCopiedWrong(OLD_REVIEW, "writer", "NEW.made_change := false"),
                        // One receipt of the later check is erased, so its words stay refused.
                        copiedWrong(LATER_REVIEW, set("refused", "false")),
                        personCopiedWrong(LATER_REVIEW, "named", "RETURN NULL"),
                        // A trial has no check, and its report can quote the people whom only the receipt names.
                        copiedWrong(TRIAL, "detail - 'custody'"),
                        copiedWrong(TRIAL, set("refused", "true")),
                        personCopiedWrong(TRIAL, "quoted", "RETURN NULL"),
                        // What a review recorded itself can differ from the receipts, but the server must be able to
                        // read it.
                        ownCustody(LATER_REVIEW, "- 'complete' - 'refused' - 'repositoryIds' - 'sourceJobIds'"),
                        ownCustody(LATER_REVIEW, "- 'complete'"),
                        ownCustody(LATER_REVIEW, "|| '{\"refused\": \"no\"}'"),
                        ownCustody(LATER_REVIEW, "- 'repositoryIds'"),
                        ownCustody(LATER_REVIEW, "|| '{\"repositoryIds\": [\"seven\"]}'"),
                        ownCustody(LATER_REVIEW, "|| '{\"repositoryIds\": [9223372036854775808]}'"),
                        ownCustody(LATER_REVIEW, "|| '{\"repositoryIds\": [-9223372036854775809]}'"),
                        ownCustody(LATER_REVIEW, "- 'sourceJobIds'"),
                        ownCustody(LATER_REVIEW, "|| '{\"sourceJobIds\": [\"seven\"]}'"),
                        ownCustody(LATER_REVIEW, "|| '{\"sourceJobIds\": [7]}'"),
                        ownCustody(TRIAL, "- 'complete'"))
                .map(fault -> Arguments.of(fault, notKept));
        var elsewhere = Arguments.of(
                "UPDATE person_evidence_copy SET workspace_id=981799 WHERE id='00000000-0000-4000-8000-000000981791'",
                "1 receipts are in another workspace");
        return Stream.concat(notCopied, Stream.of(elsewhere)).toList();
    }

    /** Neither the version of a check nor another field of the item says who recorded the custody. */
    @Test
    void shouldKeepTheCustodyThatAReviewRecordedItselfWhenItNamesFewerPeopleThanTheReceipts() throws Exception {
        var database = beforeTheDrop();
        // An early record does not say whether it is refused. The IDs are the least and the greatest that the server
        // can read.
        damaged(
                database,
                ownCustody(OLD_REVIEW, "- 'refused'")
                        + "; "
                        + ownCustody(
                                LATER_REVIEW, "|| '{\"repositoryIds\": [-9223372036854775808, 9223372036854775807]}'")
                        + "; "
                        + ownCustody(TRIAL, ""));
        String recorded = "SELECT concat_ws(' ', review_id, detail->'custody') FROM review_item"
                + " WHERE detail->'custody' IS NOT NULL ORDER BY review_id";
        var before = column(database, recorded);

        migrate(database);

        assertThat(before).hasSize(3);
        assertThat(column(database, recorded)).isEqualTo(before);
        assertThat(column(database, "SELECT count(*)::text FROM review_item_copied_identity WHERE workspace_id=981700"))
                .containsExactly("0");
        assertThat(column(database, "SELECT to_regclass('public.person_evidence_copy') IS NULL"))
                .containsExactly("t");
    }

    /** A copy of one upgrade that stopped before the change set that drops the receipts. */
    private static synchronized TestDatabase beforeTheDrop() throws Exception {
        var template = stopped;
        if (template == null) {
            // Not dropped after the first test, as the copy of a test is.
            template = PostgreSQLTestContainer.copyDatabase(databaseName(), rowsOfTheLastRelease());
            PracticeMigrationFixture.upgradeBeforeChangeSet(template, "prod", "1798604671463-17");
            stopped = template;
        }
        return copyOf(template);
    }

    private static synchronized TestDatabase rowsOfTheLastRelease() throws Exception {
        var template = notStarted;
        if (template == null) {
            template = PostgreSQLTestContainer.createDatabase(databaseName());
            PracticeMigrationFixture.upgradeBefore(template, "prod", CHANGELOG);
            execute(template, script("seed"));
            notStarted = template;
        }
        return template;
    }

    private static TestDatabase copyOf(TestDatabase template) {
        String name = databaseName();
        var database = TestDatabaseCleanup.copyDatabase(name, template);
        // A copy has none of the rights on the database itself.
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return database;
    }

    private static String databaseName() {
        return "kept_receipts_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** The copy writes another custody into the item than the receipts say. */
    private static String copiedWrong(String review, String detail) {
        return copyFault(
                "UPDATE ON review_item",
                review,
                "NEW.detail := (SELECT " + detail + " FROM (SELECT NEW.detail) AS copied(detail))");
    }

    private static String personCopiedWrong(String review, String subject, String change) {
        return copyFault(
                "INSERT ON review_item_copied_identity", review + " AND NEW.subject='" + subject + "'", change);
    }

    private static String copyFault(String write, String row, String change) {
        return "CREATE FUNCTION copy_fault() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW." + row + " THEN "
                + change + "; END IF; RETURN NEW; END $$; CREATE TRIGGER copy_fault BEFORE " + write
                + " FOR EACH ROW EXECUTE FUNCTION copy_fault()";
    }

    /** The review recorded a custody before the upgrade, so the copy leaves it alone. */
    private static String ownCustody(String review, String change) {
        return "UPDATE review_item SET detail=COALESCE(detail, '{}') || jsonb_build_object('custody',"
                + " '{\"complete\": true, \"refused\": false, \"repositoryIds\": [], \"sourceJobIds\": []}'::jsonb "
                + change + ") WHERE " + review;
    }

    private static String set(String field, String json) {
        return "jsonb_set(detail, '{custody," + field + "}', '" + json + "')";
    }

    /** As in an upgrade: the login that owns the schema is no superuser. */
    private static void migrate(TestDatabase database) {
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
    }

    /** Changes a row past the triggers that would refuse it. */
    private static void damaged(TestDatabase database, String update) {
        execute(database, "BEGIN; SET LOCAL session_replication_role=replica; " + update + "; COMMIT");
    }

    private static Liquibase open(TestDatabase database) throws Exception {
        var connection = PracticeMigrationFixture.dataSource(database).getConnection();
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String script(String part) throws Exception {
        return new ClassPathResource("db/cutover-seeds/check-rows." + part + ".sql")
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
