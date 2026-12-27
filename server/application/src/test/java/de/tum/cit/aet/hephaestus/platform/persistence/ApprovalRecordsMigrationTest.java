package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewTimingRepository;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The approvals and the rejections of Approve first are deleted. Feedback that only its record held back keeps the
 * rejection in its own state.
 */
@Tag("database")
class ApprovalRecordsMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-approval-records.xml";
    private static final String MARKED = "WITHHELD|RESULT_MARKED_INCORRECT";

    @Test
    void shouldStoreTheLastRejectionInTheStateOfUnsentFeedback() throws Exception {
        var database = before();
        feedback(database, 1, "ON_WORK", MARKED);
        copy(database, 1, "'WITHHELD', NULL, NULL, NULL, NULL");
        decision(database, 1, 1, "REJECT", 1);
        // The mark was removed while the work was unavailable.
        feedback(database, 2, "ON_WORK", "WITHHELD|ITEM_NOT_VISIBLE");
        PracticeMigrationFixture.execute(
                database,
                "UPDATE feedback SET composition='{\"markRestorationAwaitingWork\":true}' WHERE id='" + id(2) + "'");
        decision(database, 2, 2, "REJECT", 1);
        feedback(database, 3, "PRACTICE_PAGE", MARKED);
        decision(database, 3, 3, "APPROVE", 1);
        decision(database, 4, 3, "REJECT", 2);
        // Both decisions have one time: the higher id is the last one, as the server read it.
        feedback(database, 4, "CONVERSATION", "READY|");
        decision(database, 6, 4, "REJECT", 1);
        decision(database, 5, 4, "APPROVE", 1);
        // The provider proved that the started write is absent, so the feedback was never sent.
        feedback(database, 5, "ON_WORK", "FAILED|");
        copy(database, 5, "'FAILED', now(), 'ABSENT', NULL, NULL");
        decision(database, 7, 5, "REJECT", 1);
        PracticeMigrationFixture.execute(database, """
                UPDATE feedback_copy SET stop_reason = CASE state WHEN 'FAILED' THEN 'DELIVERY_UNCONFIRMED'
                                                                  ELSE 'RESULT_MARKED_INCORRECT' END""");

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, states(1, 5)))
                .containsExactly("1 REJECTED|", "2 REJECTED|", "3 REJECTED|", "4 REJECTED|", "5 REJECTED|");
        // Only a planned copy changes. These two have ended already.
        assertThat(
                        PracticeMigrationFixture.column(
                                database,
                                "SELECT right(id::text, 1) || ' ' || state || '|' || stop_reason FROM feedback_copy ORDER BY id"))
                .containsExactly("1 WITHHELD|RESULT_MARKED_INCORRECT", "5 FAILED|DELIVERY_UNCONFIRMED");
        assertThat(PracticeMigrationFixture.column(database, "SELECT count(*) FROM feedback_decision"))
                .containsExactly("0");
    }

    @Test
    void shouldKeepTheStateOfFeedbackThatNoRejectionHoldsBack() throws Exception {
        var database = before();
        feedback(database, 1, "ON_WORK", MARKED);
        decision(database, 1, 1, "REJECT", 1);
        decision(database, 2, 1, "APPROVE", 2);
        feedback(database, 2, "ON_WORK", "REPLACED|");
        decision(database, 3, 2, "REJECT", 1);
        feedback(database, 3, "PRACTICE_PAGE", "DELIVERED|");
        decision(database, 4, 3, "REJECT", 1);
        feedback(database, 4, "ON_WORK", MARKED);
        copy(database, 4, "'RETRACTED', now(), NULL, 'provider:4', now()");
        decision(database, 5, 4, "REJECT", 1);
        feedback(database, 5, "ON_WORK", "UNCONFIRMED|DELIVERY_UNCONFIRMED");
        copy(database, 5, "'WRITE_STARTED', now(), 'UNKNOWN', NULL, NULL");
        decision(database, 6, 5, "REJECT", 1);
        // Only a withdrawal: it hides the feedback by itself, and it stays.
        feedback(database, 6, "PRACTICE_PAGE", MARKED);
        decision(database, 7, 6, "WITHDRAW", 1);
        // The write can still be on the work, although its copy failed.
        feedback(database, 7, "ON_WORK", "FAILED|");
        copy(database, 7, "'FAILED', now(), 'UNKNOWN', NULL, NULL");
        decision(database, 8, 7, "REJECT", 1);
        // The time of the post, or the reference at the provider, proves by itself that the copy was sent.
        feedback(database, 8, "ON_WORK", MARKED);
        copy(database, 8, "'RETRACTED', NULL, NULL, NULL, now()");
        decision(database, 9, 8, "REJECT", 1);
        feedback(database, 9, "ON_WORK", MARKED);
        copy(database, 9, "'WITHHELD', NULL, NULL, 'provider:9', NULL");
        decision(database, 0, 9, "REJECT", 1);
        var before = PracticeMigrationFixture.column(database, states(1, 9));

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, states(1, 9)))
                .hasSize(9)
                .isEqualTo(before);
    }

    @Test
    void shouldEndOnlyTheWaitingSendsOfFeedbackThatItRejects() throws Exception {
        var database = before();
        feedback(database, 1, "ON_WORK", "READY|");
        decision(database, 1, 1, "REJECT", 1);
        send(database, 1, 1, "NULL");
        // A restore check still has to find out whether the provider holds this send, so it stays without a copy to
        // write.
        send(database, 2, 1, "'PENDING'");
        copy(database, 1, "'PLANNED', NULL, NULL, NULL, NULL");
        // This send has ended already.
        send(database, 4, 1, "NULL");
        PracticeMigrationFixture.execute(
                database,
                "UPDATE agent_action SET state='CANCELLED', stop_reason='EXPIRED', payload=NULL, ended_at=now()"
                        + " WHERE delivery_key='approval-records-4'");
        feedback(database, 2, "ON_WORK", "READY|");
        decision(database, 2, 2, "APPROVE", 1);
        send(database, 3, 2, "NULL");
        copy(database, 2, "'PLANNED', NULL, NULL, NULL, NULL");

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, states(1, 2))).containsExactly("1 REJECTED|", "2 READY|");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT right(id::text, 1) || ' ' || state FROM feedback_copy ORDER BY id"))
                .containsExactly("1 WITHHELD", "2 PLANNED");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT right(id::text, 1) || ' ' || state || '|' || coalesce(stop_reason, '') || '|' || (payload IS NULL)
                       || '|' || (ended_at IS NOT NULL)
                FROM agent_action ORDER BY id"""))
                .containsExactly(
                        "1 CANCELLED|WITHDRAWN|true|true",
                        "2 ADMITTED||false|false",
                        "3 ADMITTED||false|false",
                        "4 CANCELLED|EXPIRED|true|true");
    }

    @Test
    void shouldKeepTheWithdrawalsAndTheRestorationsAndRefuseTheOldActions() throws Exception {
        var database = before();
        feedback(database, 1, "PRACTICE_PAGE", "READY|");
        decision(database, 1, 1, "APPROVE", 1);
        decision(database, 2, 1, "WITHDRAW", 2);
        decision(database, 3, 1, "RESTORE", 3);
        String kept = "SELECT to_jsonb(d)::text FROM feedback_decision d WHERE action IN ('WITHDRAW','RESTORE')"
                + " ORDER BY decided_at";
        var before = PracticeMigrationFixture.column(database, kept);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, kept))
                    .hasSize(2)
                    .isEqualTo(before);
            assertThat(PracticeMigrationFixture.column(database, "SELECT count(*) FROM feedback_decision"))
                    .containsExactly("2");
            for (String action : new String[] {"APPROVE", "REJECT"}) {
                assertThatThrownBy(() -> decision(database, 9, 1, action, 4))
                        .isInstanceOf(DataIntegrityViolationException.class)
                        .hasMessageContaining("ck_feedback_decision_action");
            }
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT conname || ' ' || convalidated FROM pg_constraint
                    WHERE conrelid = 'feedback_decision'::regclass AND contype = 'c' ORDER BY conname"""))
                    .containsExactly("ck_feedback_decision_action true", "ck_feedback_decision_digest true");

            // The deleted records have no safe reverse: the rollback stops and names the backup.
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
        }
    }

    /**
     * The review timing leaves out feedback that an admin approved. Before the upgrade it asks for the approval, after it
     * for the mark in the checks. The upgrade gives the mark to exactly the feedback with an approval, so the answers are the
     * same.
     */
    @Test
    void shouldLeaveApprovedFeedbackOutOfTheTimingBeforeAndAfterTheUpgrade() throws Exception {
        var database = before();
        String composition = "\"COMPOSITION\":{\"checks\":[],\"evaluatedAt\":\"2026-10-01T00:00:00Z\"}";
        String byAServer = "\"APPROVED\":{\"checks\":[{\"stage\":\"APPROVED\",\"allowed\":true}],"
                + "\"evaluatedAt\":\"2026-10-01T00:00:59Z\"}";
        timed(database, 1, "{" + composition + "," + byAServer + "}");
        decision(database, 1, 1, "APPROVE", 1);
        timed(database, 2, "{" + composition + "}");
        decision(database, 2, 2, "APPROVE", 1);
        decision(database, 3, 2, "APPROVE", 2);
        // The old query asked for any approval, also with a later rejection.
        timed(database, 3, "{}");
        decision(database, 4, 3, "APPROVE", 1);
        decision(database, 5, 3, "REJECT", 2);
        // No approval: a withdrawal alone, and no decision.
        timed(database, 4, "{" + composition + "}");
        decision(database, 6, 4, "WITHDRAW", 1);
        timed(database, 5, "{}");
        // A server that refused an approval wrote the mark too, but no decision. The feedback was posted later.
        String refused = "\"APPROVED\":{\"checks\":[{\"stage\":\"APPROVED\",\"allowed\":false}],"
                + "\"evaluatedAt\":\"2026-10-01T00:00:59Z\"}";
        timed(database, 6, "{" + composition + "," + refused + "}");
        // The refusal of a second approval wrote over the mark of the first one.
        timed(database, 7, "{" + refused + "}");
        decision(database, 7, 7, "APPROVE", 1);
        String now = timelines();
        String earlier = now.replace("f.checks->'APPROVED' IS NULL", """
                NOT EXISTS(SELECT 1 FROM feedback_decision d WHERE d.workspace_id=f.workspace_id
                    AND d.feedback_id=f.id AND d.action='APPROVE')""");
        assertThat(earlier).isNotEqualTo(now);
        assertThat(timedReviews(database, earlier)).containsExactly("4", "5", "6");

        upgrade(database);

        assertThat(timedReviews(database, now)).containsExactly("4", "5", "6");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT right(id::text, 1) || ' ' || (checks -> 'COMPOSITION' IS NOT NULL) || ' '
                       || coalesce((checks -> 'APPROVED')::text, 'none') FROM feedback ORDER BY id"""))
                .containsExactly(
                        "1 true {\"checks\": [{\"stage\": \"APPROVED\", \"allowed\": true}],"
                                + " \"evaluatedAt\": \"2026-10-01T00:00:59Z\"}",
                        "2 true {\"checks\": [], \"evaluatedAt\": \"2026-10-01T00:02:00.000000Z\"}",
                        "3 false {\"checks\": [], \"evaluatedAt\": \"2026-10-01T00:01:00.000000Z\"}",
                        "4 true none",
                        "5 false none",
                        "6 true none",
                        "7 false {\"checks\": [{\"stage\": \"APPROVED\", \"allowed\": false}],"
                                + " \"evaluatedAt\": \"2026-10-01T00:00:59Z\"}");
    }

    /**
     * The conversion seed runs on each release an upgrade can start from: the starting schema (v1.0.0-rc.31), a later release
     * before this change set, and a release that already has it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldGiveTheSeededRowsTheirExpectedDisposition(String release) throws Exception {
        String name = "approval_records_seed_" + UUID.randomUUID().toString().replace("-", "");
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
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        // The seed turns the foreign keys off, which only a superuser may do.
        var administrator = PostgreSQLTestContainer.administrator();
        PracticeMigrationFixture.execute(
                new TestDatabase(owner.jdbcUrl(), administrator.username(), administrator.password()),
                file("approval-records.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, file("approval-records.expect.sql"));
    }

    private static TestDatabase before() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "approval_records_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        return database;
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

    /** Inserts posted feedback {@code n} with these checks, on a finished review of its own. */
    private static void timed(TestDatabase database, int n, String checks) {
        String review = "00000000-0000-0000-0000-00000097974" + n;
        PracticeMigrationFixture.execute(database, """
                INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,version_kind,
                                   audience,completed_at)
                VALUES('%s',978001,978006,'ITEM','native-v1','REQUEST','COMPLETE',now(),'ITEM_REVISION','PERSONAL',now());
                """.formatted(review));
        feedback(database, n, "ON_WORK", "DELIVERED|");
        PracticeMigrationFixture.execute(
                database,
                "UPDATE feedback SET review_id='" + review + "', checks='" + checks + "' WHERE id='" + id(n) + "'");
        copy(database, n, "'POSTED', now(), NULL, 'provider:" + n + "', now()");
    }

    /** Both schemas in this test still store citations in feedback_basis and posting times in feedback_copy. */
    private static String timelines() throws Exception {
        return ReviewTimingRepository.class
                .getMethod("timelines", long.class, Collection.class, String.class, String.class)
                .getAnnotation(Query.class)
                .value()
                .replace("text_source", "feedback_basis")
                .replace("cp.posted_at", "c.posted_at")
                .replace(
                        "JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id",
                        "");
    }

    /** The last digit of each {@link #timed} review whose first post the query counts. */
    private static List<@Nullable String> timedReviews(TestDatabase database, String query) {
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        return JdbcClient.create(source)
                .sql("SELECT right(id::text, 1) FROM (" + query + ") t WHERE firstPostedAt IS NOT NULL ORDER BY id")
                .param("workspaceId", 978001L)
                .param(
                        "ids",
                        IntStream.rangeClosed(1, 7)
                                .mapToObj(n -> UUID.fromString("00000000-0000-0000-0000-00000097974" + n))
                                .toList())
                .param("readableTeams", "{}")
                .param("endedReviews", "{}")
                .query(String.class)
                .list();
    }

    private static String id(int n) {
        return "00000000-0000-0000-0000-00000097970" + n;
    }

    /** Inserts feedback {@code n}; {@code state} is its state and its stop reason, which can be empty. */
    private static void feedback(TestDatabase database, int n, String destination, String state) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,stop_reason,
                                     body,delivered_at)
                VALUES('%1$s',978001,'00000000-0000-0000-0000-000000978011',978006,978003,'%2$s',
                       split_part('%3$s','|',1),nullif(split_part('%3$s','|',2),''),'Explain the purpose.',
                       CASE WHEN '%3$s'='DELIVERED|' THEN now() END);
                """.formatted(id(n), destination, state));
    }

    /** {@code facts}: state, write_started_at, readback, external_ref and posted_at of the summary. */
    private static void copy(TestDatabase database, int feedback, String facts) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,write_key,
                                          state,write_started_at,readback,external_ref,posted_at)
                VALUES('00000000-0000-0000-0000-00000097971%1$d',978001,'%2$s','SUMMARY',0,'key-%1$d',%3$s);
                """.formatted(feedback, id(feedback), facts));
    }

    private static void decision(TestDatabase database, int n, int feedback, String action, int minute) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,content_digest,
                                              decided_at)
                VALUES('00000000-0000-0000-0000-00000097972%d',978001,'%s','%s',978003,'Decided.',repeat('a',64),
                       timestamptz '2026-10-01T00:00:00Z' + %d * interval '1 minute');
                """.formatted(n, id(feedback), action, minute));
    }

    private static void send(TestDatabase database, int n, int feedback, String restoreOutcome) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,
                                         subject_account_id,attempts,max_attempts,next_attempt_at,created_at,updated_at,
                                         restore_outcome,restore_barrier_at)
                VALUES('00000000-0000-0000-0000-00000097973%1$d',978001,'DELIVER_FEEDBACK','feedback:%2$s',
                       'feedback:%2$s:%1$d:POST','approval-records-%1$d','ADMITTED','{}',978003,0,3,now(),now(),now(),
                       %3$s,CASE WHEN %3$s IS NOT NULL THEN now() END);
                """.formatted(n, id(feedback), restoreOutcome));
    }

    private static String states(int first, int last) {
        return "SELECT right(id::text,1) || ' ' || state || '|' || coalesce(stop_reason,'') FROM feedback WHERE id BETWEEN '"
                + id(first) + "' AND '" + id(last) + "' ORDER BY id";
    }

    private static String file(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                ApprovalRecordsMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
