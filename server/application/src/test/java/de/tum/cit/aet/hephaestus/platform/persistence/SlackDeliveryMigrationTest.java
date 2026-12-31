package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
class SlackDeliveryMigrationTest {
    private static final String CHANGELOG = "-feat-runtime.xml";
    private static final String REPLY = "slack:T1/D1/101.1?question=00000000-0000-0000-0000-000000978060";
    private static final String EARLIER = "slack:T1/D1?after=100.1&answers=1";

    @Test
    void shouldKeepRedactedAnswersAndExpireOnlyTheDeletedFeedbackLocations() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "slack_locations_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedFeedbackParent(database);
        var source = PracticeMigrationFixture.dataSource(database);
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                UPDATE feedback_copy SET conversation_turn_id='00000000-0000-0000-0000-000000978053',
                    chat_state='WRITE_STARTED', chat_write_started_at=now(), chat_last_error='Unconfirmed'
                WHERE id='00000000-0000-0000-0000-000000978045';
                UPDATE agent_run SET state='ENDED',leased_until=NULL,stop_reason='COMPLETED',ended_at=now()
                WHERE id='00000000-0000-0000-0000-000000978058';
                UPDATE conversation_turn SET status='DONE',surface='SLACK',finished_at=now()
                WHERE id='00000000-0000-0000-0000-000000978053';
                UPDATE conversation_entry SET surface='SLACK',slack_ts='101.1',redacted_at=now(),payload=NULL,text=''
                WHERE id='00000000-0000-0000-0000-000000978052';
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,
                    turn_id,created_at,slack_ts,slack_post_team_id,slack_post_channel_id)
                VALUES ('00000000-0000-0000-0000-000000978060',978001,'00000000-0000-0000-0000-000000978051',
                    978003,2,'USER','SLACK','Question','00000000-0000-0000-0000-000000978053',now(),'100.1','T1','D1');
                INSERT INTO agent_action(id, workspace_id,kind,lane_key,idempotency_key,delivery_key,
                    max_attempts,next_attempt_at,created_at,updated_at,state,attempts,lease_epoch,ended_at,
                    stop_reason,wanted,seen,slack_retry_block)
                SELECT gen_random_uuid(),978001,'SLACK_POST',key,key,key,3,now(),now(),now(),'DONE',2,2,now(),
                    'COMPLETED','GONE','GONE','REPEATED'
                FROM (VALUES ('slack_reply:00000000-0000-0000-0000-000000978060')) AS post(key);
                UPDATE conversation SET slack_team_id='T2',slack_channel_id='D2',slack_user_id='U2'
                WHERE id='00000000-0000-0000-0000-000000978051';
                INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)
                VALUES ('00000000-0000-0000-0000-000000978062',978001,978007,now(),now());
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,created_at,slack_ts)
                VALUES ('00000000-0000-0000-0000-000000978061',978001,'00000000-0000-0000-0000-000000978051',
                        978003,3,'ANSWER','SYSTEM','Older message',now(),'102.1'),
                       (gen_random_uuid(),978001,'00000000-0000-0000-0000-000000978062',
                        978007,1,'ANSWER','SYSTEM','Cleared DM',now(),'103.1');
                INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at,parent_conversation_id,parent_entry_id)
                VALUES ('00000000-0000-0000-0000-000000978070',978001,978003,now(),now(),
                        '00000000-0000-0000-0000-000000978051','00000000-0000-0000-0000-000000978061');
                INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,
                    available_at,start_within_seconds,created_at,started_at,ended_at,stop_reason)
                SELECT ('00000000-0000-0000-0000-00000097808'||n)::uuid,978001,'TURN','INTERACTIVE',
                    'conversation:00000000-0000-0000-0000-000000978070','ENDED',1,1,now(),180,now(),now(),now(),'COMPLETED'
                FROM generate_series(1,3) n;
                INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,attempt,
                    run_id,started_at,created_at,finished_at)
                SELECT ('00000000-0000-0000-0000-00000097809'||n)::uuid,978001,'00000000-0000-0000-0000-000000978070',
                    978003,'thread-'||n,'DONE','SLACK',1,('00000000-0000-0000-0000-00000097808'||n)::uuid,now(),now(),now()
                FROM generate_series(1,3) n;
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,
                    turn_id,created_at,slack_ts,slack_post_team_id,slack_post_channel_id)
                SELECT ('00000000-0000-0000-0000-00000097810'||n)::uuid,978001,'00000000-0000-0000-0000-000000978070',
                    978003,n*2,'USER','SLACK','Question',('00000000-0000-0000-0000-00000097809'||n)::uuid,
                    now(),'110.'||n,'T3','D3'
                FROM generate_series(1,3) n;
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,turn_id,created_at)
                SELECT gen_random_uuid(),978001,'00000000-0000-0000-0000-000000978070',
                    978003,n*2+1,'ANSWER','SLACK','Answer',('00000000-0000-0000-0000-00000097809'||n)::uuid,now()
                FROM generate_series(1,3) n;
                INSERT INTO agent_action(id, workspace_id,kind,lane_key,idempotency_key,delivery_key,
                    max_attempts,next_attempt_at,created_at,updated_at,state,attempts,lease_epoch,ended_at,
                    stop_reason,wanted,seen)
                SELECT gen_random_uuid(),978001,'SLACK_POST',key,key,key,3,now(),now(),now(),'FAILED',1,1,now(),
                    'REJECTED','PRESENT',seen
                FROM (VALUES ('slack_reply:00000000-0000-0000-0000-000000978102','UNKNOWN'),
                             ('slack_reply:00000000-0000-0000-0000-000000978103','NOTHING')) AS post(key,seen);
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_write_key,
                    chat_write_started_at,chat_last_error,conversation_turn_id)
                SELECT gen_random_uuid(),978001,'00000000-0000-0000-0000-000000978044','CHAT_TURN',n,
                    'WRITE_STARTED','claim-'||n,now()-make_interval(hours => n-1),'Unconfirmed',
                    '00000000-0000-0000-0000-000000978091'
                FROM generate_series(1,2) n;
                """);
        jdbc.update("""
                INSERT INTO feedback_copy_location(workspace_id,copy_id,locator,recorded_at,person_account_id)
                VALUES (978001,gen_random_uuid(),?,now()-interval '30 days',978007)
                """, REPLY);

        jdbc.update("""
                INSERT INTO feedback_copy_location(workspace_id,copy_id,locator,recorded_at,person_account_id)
                VALUES (978001,gen_random_uuid(),?,now(),978007)
                """, REPLY);
        var upgrade = statement("sql");
        var check = PracticeMigrationFixture.statement(CHANGELOG, 1);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        assertThatThrownBy(() -> transaction.executeWithoutResult(_ -> {
                    jdbc.execute("""
                    INSERT INTO agent_action(id, workspace_id,kind,lane_key,idempotency_key,delivery_key,
                        max_attempts,next_attempt_at,created_at,updated_at,state,attempts,lease_epoch,payload,wanted,seen)
                    SELECT gen_random_uuid(),978001,'SLACK_POST',key,key,key,3,now(),now(),now(),'ADMITTED',0,0,
                        '{}'::jsonb,'PRESENT','NOTHING'
                    FROM (VALUES ('slack_reply:00000000-0000-0000-0000-000000978101')) AS post(key)
                    """);
                    jdbc.execute(check);
                }))
                .rootCause()
                .hasMessageContaining("Some Slack replies still wait to be sent or removed (1)");
        jdbc.execute(upgrade);
        assertThat(jdbc.queryForObject("""
                SELECT chat_locator || ' ' || chat_earlier FROM feedback_copy
                WHERE id='00000000-0000-0000-0000-000000978045'
                """, String.class)).isEqualTo(REPLY + " " + EARLIER);
        assertThat(jdbc.queryForList("""
                SELECT locator FROM feedback_copy_location WHERE workspace_id=978001 AND person_account_id=978007
                """, String.class))
                .containsExactlyInAnyOrder(
                        REPLY, EARLIER, REPLY, EARLIER, "slack:conversation/00000000-0000-0000-0000-000000978062");
        assertThat(jdbc.queryForList("""
                SELECT chat_locator FROM feedback_copy WHERE workspace_id=978001 AND
                    feedback_id='00000000-0000-0000-0000-000000978044' AND position>0 ORDER BY position
                """, String.class))
                .containsExactly(
                        "slack:T3/D3?after=110.1&thread=102.1&question=00000000-0000-0000-0000-000000978101", null);
        assertThat(jdbc.queryForObject("SELECT delete_feedback_copy_locations(978001, 'infinity')", Long.class))
                .isEqualTo(2);
        assertThat(jdbc.queryForList("""
                SELECT locator FROM feedback_copy_location WHERE workspace_id=978001 AND person_account_id=978003
                """, String.class))
                .containsExactlyInAnyOrder(
                        REPLY,
                        EARLIER,
                        "slack:T3/D3?after=110.1&answers=1",
                        "slack:T3/D3?after=110.2&answers=1",
                        "slack:T2/D2/102.1?question=00000000-0000-0000-0000-000000978061&dm=unrecorded");
        jdbc.execute(statement("rollback/sql"));
        assertThat(jdbc.queryForList(
                        "SELECT locator FROM feedback_copy_location WHERE workspace_id=978001", String.class))
                .containsExactly(REPLY);
    }

    private static String statement(String path) throws Exception {
        var files =
                new PathMatchingResourcePatternResolver().getResources("classpath*:db/changelog/next/*" + CHANGELOG);
        assertThat(files).hasSize(1);
        try (var input = files[0].getInputStream()) {
            var document =
                    DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(input);
            var statement = XPathFactory.newInstance()
                    .newXPath()
                    .evaluate(
                            "//changeSet[sql[contains(.,'ADD CONSTRAINT ck_feedback_copy_chat_location')]]/" + path,
                            document);
            assertThat(statement).isNotBlank();
            return statement;
        }
    }
}
