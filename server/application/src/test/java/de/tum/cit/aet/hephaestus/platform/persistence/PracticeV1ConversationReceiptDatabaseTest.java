package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PracticeV1ConversationReceiptDatabaseTest {
    private static final String COPY = "00000000-0000-0000-0000-000000998172";
    /** The other conversation copy of the seed, without a write fence or an answer. */
    private static final String MIGRATED = "00000000-0000-0000-0000-000000978045";

    private static final String REFUSES_WORDS = "-fix-receipt-refuses-words.xml";
    private static final String TURN = "00000000-0000-0000-0000-000000978053";
    private static final String ANSWER = "00000000-0000-0000-0000-000000998192";
    private static final String SHOWN = "'Actual shown words.'";

    /**
     * #5519: a server of an earlier release posted the shown words after the first upgrade step cleared them. The
     * upgrade clears them again, also after the answer was deleted, and expires the owner's ready export. It keeps the
     * words of a receipt from 0.x, the words of a note on the work, and the export of a person without such a receipt.
     */
    @Test
    void shouldClearOnlyTheWordsThatAnEarlierReleasePostedWithAReceipt() throws Exception {
        String name = "receipt_refuses_words_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", REFUSES_WORDS);
        NativePracticeFixture.seedBeforeItemOrigins(owner);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body)
            SELECT '00000000-0000-0000-0000-000000998161',workspace_id,review_id,item_id,person_account_id,
                'CONVERSATION','READY','Prepared brief.' FROM feedback WHERE id='00000000-0000-0000-0000-000000978044';
            """);
        seedConversation(owner, true);
        claim(owner, true);
        answer(owner);
        complete(owner);
        PracticeMigrationFixture.execute(owner, boundReceiptWithWords());
        migratedReceipt(owner, true);
        // The server delivers the feedback in the transaction of its receipt. The last two receipts lost their answer,
        // and
        // hold only an answer.
        PracticeMigrationFixture.execute(owner, """
                UPDATE feedback SET state='DELIVERED',delivered_at='2026-02-01T00:01:00Z'
                WHERE id='00000000-0000-0000-0000-000000998161';
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,state,
                    write_key,write_started_at,posted_at,conversation_entry_id)
                VALUES('00000000-0000-0000-0000-000000998173',978001,'00000000-0000-0000-0000-000000978041',
                    'LINE_NOTE',1,'Explain the retry.','retry.ts',10,12,'NEW','POSTED','note-key',now(),now(),NULL),
                  ('00000000-0000-0000-0000-000000998174',978001,'00000000-0000-0000-0000-000000998161',
                    'CHAT_TURN',1,'Words of a deleted answer.',NULL,NULL,NULL,NULL,'POSTED','deleted-key',now(),now(),NULL),
                  ('00000000-0000-0000-0000-000000998175',978001,'00000000-0000-0000-0000-000000998161',
                    'CHAT_TURN',2,'Words without a fence.',NULL,NULL,NULL,NULL,'POSTED','bound-key',NULL,now(),
                    '00000000-0000-0000-0000-000000998192');
                """);
        for (String account : new String[] {"978003", "978007"}) {
            PracticeMigrationFixture.execute(owner, """
                    WITH fence AS MATERIALIZED (SELECT pg_advisory_xact_lock(hashtext('account-export-sources'),
                        hashtext('%1$s') & 63) AS taken)
                    INSERT INTO account_export(account_id,status,expires_at,payload)
                    SELECT %1$s,'READY',now() + interval '1 day','\\x01' FROM fence
                    """.formatted(account));
        }

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", REFUSES_WORDS);

            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT right(id::text,6) || ' ' || COALESCE(body,'no words') FROM feedback_copy"
                                    + " WHERE kind<>'SUMMARY' ORDER BY id"))
                    .containsExactly(
                            "978045 Words from 0.x.",
                            "998172 no words",
                            "998173 Explain the retry.",
                            "998174 no words",
                            "998175 no words");
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT account_id || ' ' || status FROM account_export ORDER BY account_id"))
                    .containsExactly("978003 EXPIRED", "978007 READY");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT convalidated::text FROM pg_constraint"
                                    + " WHERE conname = 'ck_feedback_copy_chat_turn_keeps_no_words'"))
                    .containsExactly("true");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", REFUSES_WORDS))
                    .as("the cleared words cannot come back")
                    .isInstanceOf(LiquibaseException.class)
                    .hasStackTraceContaining("restore the verified pre-upgrade database backup");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT (pg_get_functiondef('guard_feedback_copy_fence'::regproc)"
                                    + " LIKE '%must contain the words the completed answer showed%')::text || '|' ||"
                                    + " EXISTS(SELECT 1 FROM pg_constraint"
                                    + " WHERE conname='ck_feedback_copy_chat_turn_keeps_no_words')"))
                    .as("the steps before it went back: the earlier guard stands, and the check is gone")
                    .containsExactly("true|false");
        }
    }

    /** Feedback in a conversation is a row of the plan now. A receipt of an earlier release stays as it is. */
    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRefuseANewReceiptInAConversationAndKeepAnEarlierOne(String context) throws Exception {
        var database = NativePracticeFixture.feedbackParent(context);
        reject(
                database,
                "UPDATE feedback_copy SET chat_state='WRITE_STARTED',chat_write_started_at=now() WHERE id='" + MIGRATED
                        + "'",
                "55000");
        migratedReceipt(database, false);
        reject(database, "UPDATE feedback_copy SET chat_posted_at=now() WHERE id='" + MIGRATED + "'", "55000");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,body,chat_write_key,
                    chat_posted_at,chat_write_started_at)
                VALUES(gen_random_uuid(),978001,'00000000-0000-0000-0000-000000978044','CHAT_TURN',1,'POSTED',
                    'Actual shown words.','second-chat-key',now(),now())
                """))
                .rootCause()
                .hasMessageContaining("ck_feedback_copy_chat_turn_keeps_no_words");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepOnWorkWordsAndAnchorsImmutableAfterTheFence(String context) throws Exception {
        var database = NativePracticeFixture.feedbackParent(context);
        PracticeMigrationFixture.execute(database, """
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side)
            VALUES('00000000-0000-0000-0000-000000998173',978001,'00000000-0000-0000-0000-000000978041','LINE_NOTE',1,'Explain the retry.','retry.ts',10,12,'NEW');
            INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker)
            VALUES('00000000-0000-0000-0000-000000998173',978001,'00000000-0000-0000-0000-000000978041','PRESENT','NOTHING','PLANNED','fixed-note-key','fixed-note-marker');
            UPDATE comment_placement SET state='WRITE_STARTED',write_started_at='2026-02-01T00:00:00Z'
            WHERE copy_id='00000000-0000-0000-0000-000000998173';
            """);
        for (String change : new String[] {
            "body='Other words.'",
            "path='other.ts'",
            "start_line=11",
            "end_line=13",
            "side='OLD'",
            "write_key='other-key'",
            "write_marker='other-marker'"
        }) {
            reject(
                    database,
                    (change.startsWith("write_")
                                    ? "UPDATE comment_placement SET " + change + " WHERE copy_id="
                                    : "UPDATE feedback_copy SET " + change + " WHERE id=")
                            + "'00000000-0000-0000-0000-000000998173'",
                    "55000");
        }
        PracticeMigrationFixture.execute(
                database,
                "UPDATE feedback_copy SET kind='FILE_NOTE' WHERE id='00000000-0000-0000-0000-000000998173';"
                        + "UPDATE comment_placement SET state='POSTED',posted_at='2026-02-01T00:01:00Z',external_ref='confirmed-note'"
                        + " WHERE copy_id='00000000-0000-0000-0000-000000998173'");
    }

    private static void seedConversation(TestDatabase database, boolean previous) {
        PracticeMigrationFixture.execute(database, """
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,%sstate,%swrite_key)
            VALUES('00000000-0000-0000-0000-000000998172',978001,'00000000-0000-0000-0000-000000998161',
                'CHAT_TURN',0,'PLANNED','fixed-chat-key');
            INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,turn_id,created_at)
            VALUES('00000000-0000-0000-0000-000000998192',978001,'00000000-0000-0000-0000-000000978051',978003,2,'ANSWER','APP',
                '',NULL,'00000000-0000-0000-0000-000000978053','2026-02-01T00:00:00Z');
            INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)
            VALUES('00000000-0000-0000-0000-000000998193',978001,978007,'2026-02-01T00:00:00Z','2026-02-01T00:00:00Z');
            INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,leased_until,
                available_at,start_within_seconds,created_at,started_at)
            VALUES('00000000-0000-0000-0000-000000998196',978001,'TURN','INTERACTIVE',
                'conversation:00000000-0000-0000-0000-000000998193','LEASED',0,1,now()+interval '5 minutes',
                '2026-02-01T00:00:00Z',180,'2026-02-01T00:00:00Z','2026-02-01T00:00:00Z');
            INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,attempt,run_id,started_at,
                created_at)
            VALUES('00000000-0000-0000-0000-000000998195',978001,'00000000-0000-0000-0000-000000998193',978007,
                'foreign-turn','RUNNING','APP',1,'00000000-0000-0000-0000-000000998196','2026-02-01T00:00:00Z',
                '2026-02-01T00:00:00Z');
            INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,turn_id,created_at)
            VALUES('00000000-0000-0000-0000-000000998194',978001,'00000000-0000-0000-0000-000000998193',978007,1,'ANSWER','APP',
                'Another developer.','00000000-0000-0000-0000-000000998195','2026-02-01T00:00:00Z');
            """.formatted(previous ? "" : "chat_", previous ? "" : "chat_"));
    }

    /** A posted receipt as the 1.0 upgrade brought it from 0.x: words, but no write fence and no answer. */
    private static void migratedReceipt(TestDatabase database, boolean previous) {
        PracticeMigrationFixture.execute(
                database,
                ("UPDATE feedback_copy SET chat_state='POSTED',chat_posted_at='2026-01-01T00:00:00Z',body='Words from 0.x.'"
                                + " WHERE id='" + MIGRATED + "'")
                        .replace("chat_", previous ? "" : "chat_"));
    }

    private static void claim(TestDatabase database, boolean previous) throws SQLException {
        PracticeMigrationFixture.execute(
                database,
                ("UPDATE feedback_copy SET chat_state='WRITE_STARTED',"
                                + "chat_write_started_at='2026-02-01T00:00:00Z',conversation_turn_id='" + TURN
                                + "' WHERE id='"
                                + COPY
                                + "'")
                        .replace("chat_", previous ? "" : "chat_"));
    }

    /**
     * Hephaestus's answer: its own words, its show_feedback calls for this and another feedback, and the successful result
     * of the call for this feedback.
     */
    private static void answer(TestDatabase database) {
        PracticeMigrationFixture.execute(database, """
            UPDATE conversation_entry SET text='Some context.',payload='{"type":"message","id":"a1","message":{
                "role":"assistant","content":[{"type":"text","text":"Some context."},
                {"type":"toolCall","id":"call-1","name":"show_feedback","arguments":{
                    "feedbackId":"00000000-0000-0000-0000-000000998161","text":"Actual shown words."}},
                {"type":"toolCall","id":"call-2","name":"show_feedback","arguments":{
                    "feedbackId":"00000000-0000-0000-0000-000000978044","text":"Other feedback."}}]}}'::jsonb
            WHERE id='00000000-0000-0000-0000-000000998192';
            INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,turn_id,created_at)
            VALUES('00000000-0000-0000-0000-000000998196',978001,'00000000-0000-0000-0000-000000978051',978003,3,
                'TOOL_RESULT','APP','','{"type":"message","id":"r1","message":{"role":"toolResult",
                "toolCallId":"call-1","toolName":"show_feedback","isError":false,
                "content":[{"type":"text","text":"Shown"}]}}'::jsonb,
                '00000000-0000-0000-0000-000000978053','2026-02-01T00:00:00Z');
            """);
    }

    private static void complete(TestDatabase database) {
        PracticeMigrationFixture.execute(
                database,
                "UPDATE agent_run SET state='ENDED',leased_until=NULL,stop_reason='COMPLETED',ended_at=now()"
                        + " WHERE id=(SELECT run_id FROM conversation_turn WHERE id='" + TURN + "');"
                        + " UPDATE conversation_turn SET status='DONE',finished_at='2026-02-01T00:00:50Z' WHERE id='"
                        + TURN
                        + "'");
    }

    /** The receipt as a server of an earlier release posts it: with its answer and the words that the answer shows. */
    private static String boundReceiptWithWords() {
        return "UPDATE feedback_copy SET state='POSTED',posted_at='2026-02-01T00:01:00Z',body=" + SHOWN
                + ",conversation_entry_id='" + ANSWER + "' WHERE id='" + COPY + "'";
    }

    private static void reject(TestDatabase database, String sql, String sqlState) {
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, sql))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        exception -> assertThat(exception.getSQLState()).isEqualTo(sqlState));
    }
}
