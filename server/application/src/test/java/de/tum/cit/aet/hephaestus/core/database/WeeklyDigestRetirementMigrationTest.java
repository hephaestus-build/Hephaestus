package de.tum.cit.aet.hephaestus.core.database;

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

/**
 * The release that retires the weekly digest deletes its subscriptions, removes its value from the subscription check,
 * and closes the queued work that no build can run any more. Finished digests, their entries and the other kinds stay.
 */
@Tag("database")
class WeeklyDigestRetirementMigrationTest {
    private static final String CHANGELOG = "-chore-retire-weekly-digest.xml";
    private static final long WORKSPACE = 979_701;
    private static final long QUEUED_ACCOUNT = 979_711;
    private static final long LEASED_ACCOUNT = 979_712;
    private static final long FINISHED_ACCOUNT = 979_713;
    private static final long ASKING_ACCOUNT = 979_714;

    private static final String QUEUED_CONVERSATION = "00000000-0000-7000-8000-000000979711";
    private static final String LEASED_CONVERSATION = "00000000-0000-7000-8000-000000979712";
    private static final String FINISHED_CONVERSATION = "00000000-0000-7000-8000-000000979713";
    private static final String ASKING_CONVERSATION = "00000000-0000-7000-8000-000000979714";

    private static final String QUEUED_RUN = "00000000-0000-7000-8000-000000979721";
    private static final String LEASED_RUN = "00000000-0000-7000-8000-000000979722";
    private static final String FINISHED_RUN = "00000000-0000-7000-8000-000000979723";
    private static final String ASKING_RUN = "00000000-0000-7000-8000-000000979724";

    private static final String QUEUED_TURN = "00000000-0000-7000-8000-000000979731";
    private static final String LEASED_TURN = "00000000-0000-7000-8000-000000979732";
    private static final String FINISHED_TURN = "00000000-0000-7000-8000-000000979733";
    private static final String ASKING_TURN = "00000000-0000-7000-8000-000000979734";

    private static final String QUEUED_EMAIL = "00000000-0000-7000-8000-000000979741";
    private static final String WRITTEN_EMAIL = "00000000-0000-7000-8000-000000979742";
    private static final String PENDING_RESTORE_EMAIL = "00000000-0000-7000-8000-000000979743";
    private static final String QUEUED_NOTE = "00000000-0000-7000-8000-000000979744";
    private static final String SENT_EMAIL = "00000000-0000-7000-8000-000000979745";
    private static final String OTHER_EMAIL = "00000000-0000-7000-8000-000000979746";
    private static final String OTHER_POST = "00000000-0000-7000-8000-000000979747";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldCloseQueuedDigestWorkAndKeepFinishedDigestsAndOtherRows(String context) throws Exception {
        String name = "retire_digest_" + context;
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, context, CHANGELOG);
        seed(owner);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);

            // Subscriptions: only the digest rows go.
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT account_id || ' ' || kind FROM notification_subscription ORDER BY 1"))
                    .containsExactly(
                            QUEUED_ACCOUNT + " WORKSPACE_ALERTS", FINISHED_ACCOUNT + " PRODUCT_FEEDBACK_UPDATES");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT convalidated::text || ' ' || pg_get_constraintdef(oid) FROM pg_constraint"
                                    + " WHERE conrelid = 'notification_subscription'::regclass"
                                    + " AND conname = 'ck_notification_subscription_kind'"))
                    .hasSize(1)
                    .allSatisfy(definition -> assertThat(definition)
                            .startsWith("true ")
                            .doesNotContain("WEEKLY_DIGEST")
                            .contains("WORKSPACE_ALERTS", "PRODUCT_FEEDBACK_UPDATES", "PRODUCT_FEEDBACK"));
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                            INSERT INTO notification_subscription(id,account_id,kind,enabled,unsubscribe_token,version)
                            VALUES(gen_random_uuid(),%d,'WEEKLY_DIGEST',true,gen_random_uuid()::text,0)
                            """.formatted(ASKING_ACCOUNT)))
                    .hasMessageContaining("ck_notification_subscription_kind");

            // Outbox: unfinished digest actions close with the outcome the server gives such an action.
            assertThat(action(owner, QUEUED_EMAIL)).isEqualTo("CANCELLED WITHDRAWN null");
            assertThat(action(owner, QUEUED_NOTE)).isEqualTo("CANCELLED WITHDRAWN null");
            assertThat(action(owner, WRITTEN_EMAIL)).isEqualTo("UNCERTAIN LEASE_LOST_AFTER_WRITE null");
            assertThat(action(owner, PENDING_RESTORE_EMAIL)).isEqualTo("UNCERTAIN RESTORE_UNPROVEN UNPROVEN");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT (ended_at IS NOT NULL AND leased_until IS NULL AND payload IS NULL"
                                    + " AND check_after IS NULL)::text FROM agent_action WHERE id IN ('"
                                    + String.join(
                                            "','", QUEUED_EMAIL, QUEUED_NOTE, WRITTEN_EMAIL, PENDING_RESTORE_EMAIL)
                                    + "')"))
                    .containsOnly("true");
            // Finished digest actions and every other action stay as they were.
            assertThat(action(owner, SENT_EMAIL)).isEqualTo("DONE COMPLETED null");
            assertThat(action(owner, OTHER_EMAIL)).isEqualTo("ADMITTED null null");
            assertThat(action(owner, OTHER_POST)).isEqualTo("ADMITTED null null");

            // Runs and turns: queued and leased digest work ends as a cancelled run and a stopped turn.
            assertThat(run(owner, QUEUED_RUN)).isEqualTo("ENDED CANCELLED true null");
            assertThat(run(owner, LEASED_RUN)).isEqualTo("ENDED CANCELLED true null");
            assertThat(turn(owner, QUEUED_TURN)).isEqualTo("STOPPED true");
            assertThat(turn(owner, LEASED_TURN)).isEqualTo("STOPPED true");
            // A finished digest, its turn and its entry stay, and so does the work of a question.
            assertThat(run(owner, FINISHED_RUN)).isEqualTo("ENDED COMPLETED true null");
            assertThat(turn(owner, FINISHED_TURN)).isEqualTo("DONE true");
            assertThat(run(owner, ASKING_RUN)).isEqualTo("QUEUED null false null");
            assertThat(turn(owner, ASKING_TURN)).isEqualTo("QUEUED false");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT kind || ' ' || surface || ' ' || (redacted_at IS NULL)::text"
                                    + " FROM conversation_entry WHERE kind = 'DIGEST' ORDER BY turn_id"))
                    .containsExactly("DIGEST SYSTEM true", "DIGEST SYSTEM true", "DIGEST SYSTEM true");

            // The step changes stored data that no step can restore.
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG))
                    .hasMessageContaining("restore the verified pre-upgrade database backup");
        }
    }

    private static String action(TestDatabase database, String id) {
        return PracticeMigrationFixture.column(
                        database,
                        "SELECT state || ' ' || COALESCE(stop_reason, 'null') || ' ' || COALESCE(restore_outcome, 'null')"
                                + " FROM agent_action WHERE id = '" + id + "'")
                .getFirst();
    }

    private static String run(TestDatabase database, String id) {
        return PracticeMigrationFixture.column(
                        database,
                        "SELECT state || ' ' || COALESCE(stop_reason, 'null') || ' ' || (ended_at IS NOT NULL)::text"
                                + " || ' ' || COALESCE(leased_until::text, 'null') FROM agent_run WHERE id = '" + id
                                + "'")
                .getFirst();
    }

    private static String turn(TestDatabase database, String id) {
        return PracticeMigrationFixture.column(
                        database,
                        "SELECT status || ' ' || (finished_at IS NOT NULL)::text FROM conversation_turn WHERE id = '"
                                + id + "'")
                .getFirst();
    }

    private static void seed(TestDatabase database) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(%1$d,'w%1$d','W%1$d','w%1$d','ORG','ACTIVE');
                INSERT INTO account(id,display_name) VALUES(%2$d,'Queued'),(%3$d,'Leased'),(%4$d,'Finished'),(%5$d,'Asking');
                INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)
                VALUES('%6$s',%1$d,%2$d,now(),now()),('%7$s',%1$d,%3$d,now(),now()),
                      ('%8$s',%1$d,%4$d,now(),now()),('%9$s',%1$d,%5$d,now(),now());

                -- Subscriptions: two digest rows, one of another kind for the same account, one for a finished digest.
                INSERT INTO notification_subscription(id,account_id,kind,enabled,unsubscribe_token,version)
                VALUES(gen_random_uuid(),%2$d,'WEEKLY_DIGEST',true,gen_random_uuid()::text,0),
                      (gen_random_uuid(),%2$d,'WORKSPACE_ALERTS',true,gen_random_uuid()::text,0),
                      (gen_random_uuid(),%3$d,'WEEKLY_DIGEST',true,gen_random_uuid()::text,0),
                      (gen_random_uuid(),%4$d,'PRODUCT_FEEDBACK_UPDATES',true,gen_random_uuid()::text,0);
                """.formatted(
                        WORKSPACE,
                        QUEUED_ACCOUNT,
                        LEASED_ACCOUNT,
                        FINISHED_ACCOUNT,
                        ASKING_ACCOUNT,
                        QUEUED_CONVERSATION,
                        LEASED_CONVERSATION,
                        FINISHED_CONVERSATION,
                        ASKING_CONVERSATION));
        // A turn, its run and its stimulus must exist together when the transaction commits.
        PracticeMigrationFixture.execute(database, """
                BEGIN;
                INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,leased_until,
                    available_at,created_at,started_at,ended_at,stop_reason)
                VALUES('%1$s',%5$d,'DIGEST','BACKGROUND','conversation:%9$s','QUEUED',0,0,NULL,now(),now(),NULL,NULL,NULL),
                      ('%2$s',%5$d,'DIGEST','BACKGROUND','conversation:%10$s','LEASED',1,1,now() + interval '5 minutes',
                       now(),now(),now(),NULL,NULL),
                      ('%3$s',%5$d,'DIGEST','BACKGROUND','conversation:%11$s','ENDED',1,1,NULL,now(),now(),now(),now(),
                       'COMPLETED'),
                      ('%4$s',%5$d,'TURN','INTERACTIVE','conversation:%12$s','QUEUED',0,0,NULL,now(),now(),NULL,NULL,NULL);
                INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,surface,status,attempt,
                    run_id,created_at,queued_at,started_at,finished_at)
                VALUES('%13$s',%5$d,'%9$s',%6$d,'digest-queued','SYSTEM','QUEUED',0,'%1$s',now(),now(),NULL,NULL),
                      ('%14$s',%5$d,'%10$s',%7$d,'digest-leased','SYSTEM','RUNNING',1,'%2$s',now(),now(),now(),NULL),
                      ('%15$s',%5$d,'%11$s',%8$d,'digest-finished','SYSTEM','DONE',1,'%3$s',now(),now(),now(),now()),
                      ('%16$s',%5$d,'%12$s',%17$d,'question','APP','QUEUED',0,'%4$s',now(),now(),NULL,NULL);
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,
                    turn_id,created_at)
                VALUES(gen_random_uuid(),%5$d,'%9$s',%6$d,1,'DIGEST','SYSTEM','Weekly recap',
                       '{"window":{"weekStart":"2026-10-05","zone":"UTC"},"feedbackIds":[],"changeKeys":[]}','%13$s',now()),
                      (gen_random_uuid(),%5$d,'%10$s',%7$d,1,'DIGEST','SYSTEM','Weekly recap',
                       '{"window":{"weekStart":"2026-10-05","zone":"UTC"},"feedbackIds":[],"changeKeys":[]}','%14$s',now()),
                      (gen_random_uuid(),%5$d,'%11$s',%8$d,1,'DIGEST','SYSTEM','Weekly recap',
                       '{"window":{"weekStart":"2026-10-05","zone":"UTC"},"feedbackIds":[],"changeKeys":[]}','%15$s',now()),
                      (gen_random_uuid(),%5$d,'%12$s',%17$d,1,'USER','APP','Why?',NULL,'%16$s',now());
                COMMIT;
                """.formatted(
                        QUEUED_RUN,
                        LEASED_RUN,
                        FINISHED_RUN,
                        ASKING_RUN,
                        WORKSPACE,
                        QUEUED_ACCOUNT,
                        LEASED_ACCOUNT,
                        FINISHED_ACCOUNT,
                        QUEUED_CONVERSATION,
                        LEASED_CONVERSATION,
                        FINISHED_CONVERSATION,
                        ASKING_CONVERSATION,
                        QUEUED_TURN,
                        LEASED_TURN,
                        FINISHED_TURN,
                        ASKING_TURN,
                        ASKING_ACCOUNT));
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,
                    subject_account_id,attempts,max_attempts,next_attempt_at,created_at,updated_at,lease_epoch,
                    leased_until,write_started_at,restore_barrier_at,restore_outcome,check_after)
                VALUES
                  -- An email that waits: it ends withdrawn.
                  ('%1$s',NULL,'EMAIL','email:digest:a','email:digest:a','v0:email:digest:a','ADMITTED',
                   '{"kind":"WEEKLY_DIGEST","event":{"accountId":%8$d}}',%8$d,0,3,now(),now(),now(),0,NULL,NULL,NULL,NULL,NULL),
                  -- An email whose write started under a lease: it may have been sent.
                  ('%2$s',NULL,'EMAIL','email:digest:b','email:digest:b','v0:email:digest:b','EXECUTING',
                   '{"kind":"WEEKLY_DIGEST","event":{"accountId":%9$d}}',%9$d,1,3,now(),now(),now(),1,
                   now() + interval '5 minutes',now(),NULL,NULL,NULL),
                  -- An email that a restore check still has to prove.
                  ('%3$s',NULL,'EMAIL','email:digest:c','email:digest:c','v0:email:digest:c','ADMITTED',
                   '{"kind":"WEEKLY_DIGEST","event":{"accountId":%8$d}}',%8$d,0,3,now(),now(),now(),0,NULL,NULL,
                   now(),'PENDING',now()),
                  -- A note in Slack that waits.
                  ('%4$s',%7$d,'SLACK_POST','lane:digest','slack_digest:00000000-0000-7000-8000-0000000797aa',
                   'v0:slack_digest:00000000-0000-7000-8000-0000000797aa','ADMITTED',
                   '{"entryId":"00000000-0000-7000-8000-0000000797aa"}',%8$d,0,3,now(),now(),now(),0,NULL,NULL,NULL,NULL,NULL),
                  -- Another kind of email and another kind of post wait too, and stay.
                  ('%6$s',NULL,'EMAIL','email:other','email:other','v0:email:other','ADMITTED',
                   '{"kind":"TEST_MESSAGE"}',%8$d,0,3,now(),now(),now(),0,NULL,NULL,NULL,NULL,NULL),
                  ('%10$s',%7$d,'SLACK_POST','lane:reply','slack_reply:00000000-0000-7000-8000-0000000797bb',
                   'v0:slack_reply:00000000-0000-7000-8000-0000000797bb','ADMITTED',
                   '{"entryId":"00000000-0000-7000-8000-0000000797bb"}',%8$d,0,3,now(),now(),now(),0,NULL,NULL,NULL,NULL,NULL);
                -- A digest email that was sent.
                INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,
                    subject_account_id,attempts,max_attempts,next_attempt_at,created_at,updated_at,ended_at,stop_reason)
                VALUES('%5$s',NULL,'EMAIL','email:digest:sent','email:digest:sent','v0:email:digest:sent','DONE',NULL,
                    %8$d,1,3,now(),now(),now(),now(),'COMPLETED');
                """.formatted(
                        QUEUED_EMAIL,
                        WRITTEN_EMAIL,
                        PENDING_RESTORE_EMAIL,
                        QUEUED_NOTE,
                        SENT_EMAIL,
                        OTHER_EMAIL,
                        WORKSPACE,
                        QUEUED_ACCOUNT,
                        LEASED_ACCOUNT,
                        OTHER_POST));
    }
}
