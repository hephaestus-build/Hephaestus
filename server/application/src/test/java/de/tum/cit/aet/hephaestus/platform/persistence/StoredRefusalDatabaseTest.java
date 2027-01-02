package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The writes that the migrated schema refuses, whatever code sends them. {@link StoredTransitionQualificationTest} is
 * the other direction: the writes that it must accept.
 *
 * <p>Each write starts from the rows of {@link NativePracticeFixture#feedbackParent}, in a transaction of its own
 * that rolls back. It names the check, key, message or SQLSTATE that refuses it, so a write that fails for another
 * reason fails the test.
 */
@Tag("database")
class StoredRefusalDatabaseTest {

    private static final String REVIEW = "00000000-0000-0000-0000-000000978011";
    private static final String RESULT = "00000000-0000-0000-0000-000000978021";

    private static final String MONITORED_REPOSITORY = """
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,server_url,origin,github_installation_id,config)
            VALUES(978120,978001,'GITHUB','978120','DISCONNECTED','https://github.com','https://github.com',978120,'{"mode":"GITHUB_APP"}');
            INSERT INTO github.connected_repository(id,workspace_id,connection_id,server_id,generated_paths,name_with_owner,native_id)
            VALUES(978120,978001,978120,(SELECT id FROM integration_server WHERE type='GITHUB' AND server_url='https://github.com'),'{}','course/repo',978120);
            """;

    private static final String CALL_POOL =
            "INSERT INTO llm_call_pool(id,slug,display_name,created_at) VALUES(978130,'refusals','Refusals',now());";

    private static final String LEDGER_CALL = """
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,lease_epoch,
                call_state,model_kind,model,input_tokens,cost_usd,pricing_state,initial_pricing_state,
                applied_per_1m_input_usd,started_at,occurred_at)
            VALUES('00000000-0000-0000-0000-000000978140',978001,'PRACTICE_REVIEW','REVIEW_JOB',gen_random_uuid(),0,1,
                'ENDED','CHAT','frozen-model',77,0.5,'PRICED','PRICED',2,now(),now());
            """;

    private static final String UNCERTAIN_ACTION = """
            INSERT INTO agent_action(id,workspace_id,kind,operation,lane_key,idempotency_key,delivery_key,state,attempts,
                max_attempts,write_started_at,stop_reason,ended_at,created_at,updated_at,next_attempt_at, wanted, seen)
            VALUES('00000000-0000-0000-0000-000000978150',978001,'WORK_COMMENT','POST','work-target:978001:github:123#31',
                'proof-action','work:v1:proof-action','UNCERTAIN',1,3,now(),'WRITE_UNCONFIRMED',now(),now(),now(),now(), 'PRESENT', 'UNKNOWN');
            """;

    private static final String GITLAB_APPROVAL = """
            INSERT INTO integration_server(id,type,server_url) VALUES(978170,'GITLAB','https://gitlab-978170.test');
            INSERT INTO provider_user(id,provider_user_key,server_id,login,avatar_url,html_url,type)
            VALUES(978171,978171,978170,'reviewer','a','h','USER');
            INSERT INTO gitlab.project(id,server_id,native_id,path_with_namespace,archived)
            VALUES(978172,978170,978172,'course/repo',false);
            INSERT INTO gitlab.merge_request(id,server_id,native_id,project_id,iid)
            VALUES(978173,978170,978173,978172,1);
            INSERT INTO gitlab.approval(merge_request_id,user_id) VALUES(978173,978171);
            """;

    private static final String NUMBERED_ISSUE = """
            INSERT INTO github.repository(id,native_id,server_id,name,name_with_owner,html_url,is_private,is_archived,is_disabled,visibility)
            SELECT 978170,978170,id,'numbers','course/numbers','https://github.com/course/numbers',false,false,false,'PUBLIC'
            FROM integration_server WHERE type='GITHUB' AND server_url='https://github.com';
            INSERT INTO github.issue(server_id,repository_id,number,state,created_at,comments_count)
            SELECT server_id,id,7,'OPEN',now(),0 FROM github.repository WHERE id=978170;
            """;

    private static final String PROGRAM_VERSION = """
            INSERT INTO plan_program(id,workspace_id,draft,revision,audience,created_at,updated_at)
            VALUES('00000000-0000-0000-0000-000000978190',978001,'{}',1,'WORKSPACE',now(),now());
            INSERT INTO plan_program_version(program_id,number,workspace_id,document,published_at)
            VALUES('00000000-0000-0000-0000-000000978190',1,978001,'{}',now());
            """;

    private static final List<Refusal> REFUSALS = List.of(
            new Refusal(
                    "a second prune boundary of the privacy journal",
                    "",
                    "INSERT INTO privacy_journal_prune_floor(id,pruned_before) VALUES(2,now())",
                    "ck_privacy_journal_prune_floor_singleton"),
            new Refusal(
                    "an assignment to a different pull request in the same workspace",
                    "INSERT INTO item(id,workspace_id,kind,source_tool,server_id,native_id) VALUES(978110,978001,'github.pull_request','GITHUB',978007,'4210')",
                    """
                    INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version)
                    VALUES('%s',978001,978004,978110,'github.pull_request','v1')""".formatted(REVIEW),
                    "outside review scope"),
            new Refusal(
                    "a repository that is visible to the workspace without a proof",
                    MONITORED_REPOSITORY,
                    """
                    UPDATE github.connected_repository
                    SET visibility_class='WORKSPACE',proof_connection_id=978120,proof_access_generation=1 WHERE id=978120""",
                    "ck_connected_repository_readers_proof"),
            new Refusal(
                    "a repository with a collection's team access proof",
                    MONITORED_REPOSITORY,
                    """
                    UPDATE github.connected_repository
                    SET visibility_class='PROVIDER_TEAM',proof_state='PROVEN',proof_reason='OPEN_TO_TEAM',
                        readers_synced_at=now(),proof_connection_id=978120,proof_access_generation=1
                    WHERE id=978120""",
                    "ck_connected_repository_readers_proof"),
            new Refusal(
                    "a channel with a collection's team access proof",
                    """
                    INSERT INTO integration_server(organization_id,type,server_url)
                    SELECT organization_id,'SLACK','https://slack.com' FROM workspace WHERE id=978001
                    ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING;
                    INSERT INTO slack.channel(id,workspace_id,server_id,slack_team_id,slack_channel_id)
                    SELECT 978120,w.id,s.id,'T978001','C978120' FROM workspace w
                    JOIN integration_server s ON s.organization_id=w.organization_id
                    WHERE w.id=978001 AND s.type='SLACK' AND s.server_url='https://slack.com'""",
                    """
                    UPDATE slack.channel
                    SET visibility_class='PROVIDER_TEAM',proof_state='PROVEN',proof_reason='OPEN_TO_TEAM',
                        readers_synced_at=now()
                    WHERE id=978120""",
                    "ck_slack_monitored_channel_readers_proof"),
            new Refusal(
                    "a proven repository with the reason of a failed proof",
                    MONITORED_REPOSITORY,
                    "UPDATE github.connected_repository SET proof_state='PROVEN',proof_reason='RATE_LIMITED' WHERE id=978120",
                    "ck_connected_repository_readers_proof"),
            new Refusal(
                    "a proof of repository access without the access that gave it",
                    MONITORED_REPOSITORY,
                    """
                    UPDATE github.connected_repository
                    SET visibility_class='RESTRICTED',proof_state='PROVEN',proof_reason='READERS_LISTED' WHERE id=978120""",
                    "ck_connected_repository_proof_key"),
            new Refusal(
                    "a reader of a repository that another workspace monitors",
                    MONITORED_REPOSITORY
                            + "INSERT INTO integration_server(id,type,server_url)"
                            + " VALUES(978121,'GITHUB','https://github-978121.test')",
                    """
                    INSERT INTO github.repository_access(workspace_id,connected_repository_id,server_id,reader_native_id)
                    VALUES(978002,978120,978121,1)""",
                    "fk_repository_access_connected_repository"),
            new Refusal(
                    "a second monitor of one repository name in a workspace",
                    MONITORED_REPOSITORY,
                    """
                    INSERT INTO github.connected_repository(id,workspace_id,connection_id,server_id,generated_paths,name_with_owner,native_id)
                    VALUES(978122,978001,978120,(SELECT id FROM integration_server WHERE type='GITHUB' AND server_url='https://github.com'),'{}','course/repo',978122)""",
                    "uk_connected_repository_path"),
            new Refusal(
                    "a failure time without its failure",
                    LEDGER_CALL,
                    "UPDATE llm_usage_event SET failed_at=now() WHERE workspace_id=978001",
                    "ck_llm_usage_event_call_failure"),
            new Refusal(
                    "a failure without its time",
                    LEDGER_CALL,
                    "UPDATE llm_usage_event SET call_failure='{\"kind\":\"upstream_stalled\",\"status\":null}'"
                            + " WHERE workspace_id=978001",
                    "ck_llm_usage_event_call_failure"),
            new Refusal(
                    "a batch call without a workspace", CALL_POOL, permit("BATCH", "NULL"), "ck_llm_call_permit_band"),
            new Refusal("a call in an unknown band", CALL_POOL, permit("TURN", "978001"), "ck_llm_call_permit_band"),
            new Refusal(
                    "an active call permit without the time of its grant",
                    CALL_POOL + permit("BATCH", "978001"),
                    "UPDATE llm_call_permit SET state='ACTIVE' WHERE pool_id=978130",
                    "ck_llm_call_permit_granted"),
            new Refusal(
                    "a resolution of an uncertain write that changes another field",
                    UNCERTAIN_ACTION,
                    "UPDATE agent_action SET uncertainty_resolution='FOUND',attempts=2 WHERE workspace_id=978001",
                    "55000"),
            new Refusal(
                    "a second resolution of an uncertain write",
                    UNCERTAIN_ACTION
                            + "UPDATE agent_action SET uncertainty_resolution='FOUND' WHERE workspace_id=978001",
                    "UPDATE agent_action SET uncertainty_resolution='ABSENT' WHERE workspace_id=978001",
                    "55000"),
            new Refusal(
                    "a second action with the delivery key of the first",
                    UNCERTAIN_ACTION,
                    """
                    INSERT INTO agent_action(id,workspace_id,kind,operation,lane_key,idempotency_key,delivery_key,state,payload,
                        max_attempts,created_at,updated_at,next_attempt_at, wanted, seen)
                    VALUES(gen_random_uuid(),978001,'WORK_COMMENT','POST','new','new','work:v1:proof-action','ADMITTED','{}',
                           3,now(),now(),now(), 'PRESENT', 'NOTHING')""",
                    "uk_agent_action_delivery_key"),
            new Refusal(
                    "a second instance action, which has no workspace, with the delivery key of the first",
                    instanceEmail("first"),
                    instanceEmail("second"),
                    "uk_agent_action_delivery_key"),
            new Refusal(
                    "a check that changes what it says",
                    "",
                    "UPDATE review_check SET summary='other' WHERE id='" + RESULT + "'",
                    "facts are immutable"),
            new Refusal(
                    "a GitLab approval without its reviewer",
                    GITLAB_APPROVAL,
                    "UPDATE gitlab.approval SET user_id=NULL WHERE merge_request_id=978173",
                    "23502"),
            new Refusal(
                    "a new GitLab approval without a reviewer",
                    GITLAB_APPROVAL,
                    "INSERT INTO gitlab.approval(merge_request_id) VALUES(978173)",
                    "23502"),
            new Refusal("a pull request with the number of an issue", NUMBERED_ISSUE, """
                    INSERT INTO github.pull_request(server_id,repository_id,number,state,created_at)
                    SELECT server_id,id,7,'OPEN',now() FROM github.repository WHERE id=978170""", "already has this number"),
            new Refusal(
                    "a changed version of a program",
                    PROGRAM_VERSION,
                    "UPDATE plan_program_version SET document='{\"name\":\"Other\"}' WHERE workspace_id=978001",
                    "a published program version never changes"),
            new Refusal(
                    "another step beside erased words in a version of a program",
                    PROGRAM_VERSION,
                    "UPDATE plan_program_version SET document='{\"name\":\"[erased]\",\"steps\":[{\"key\":\"new\"}]}'"
                            + " WHERE workspace_id=978001",
                    "a published program version never changes"),
            new Refusal("a second contact of a program", PROGRAM_VERSION + """
                    INSERT INTO account(id,display_name,status) VALUES(978192,'Ada','ACTIVE'),(978193,'Bo','ACTIVE');
                    INSERT INTO plan_program_person(program_id,role,account_id,workspace_id,created_at)
                    VALUES('00000000-0000-0000-0000-000000978190','CONTACT',978192,978001,now());
                    """, """
                    INSERT INTO plan_program_person(program_id,role,account_id,workspace_id,created_at)
                    VALUES('00000000-0000-0000-0000-000000978190','CONTACT',978193,978001,now())""", "uk_plan_program_person_one"));

    @Test
    void shouldRefuseEveryRegisteredWrite() {
        var failures = Stream.of(
                        "null",
                        "[]",
                        "{}",
                        "{\"kind\":\"upstream_status\"}",
                        "{\"kind\":null,\"status\":502}",
                        "{\"kind\":1,\"status\":502}",
                        "{\"kind\":\"\",\"status\":502}",
                        "{\"kind\":\"upstream_status\",\"status\":\"502\"}",
                        "{\"kind\":\"upstream_status\",\"status\":502.5}",
                        "{\"kind\":\"upstream_status\",\"status\":999}",
                        "{\"kind\":\"upstream_status\",\"status\":502,\"body\":\"provider text\"}")
                .map(failure -> new Refusal(
                        "the call failure " + failure,
                        LEDGER_CALL,
                        "UPDATE llm_usage_event SET call_failure='" + failure
                                + "',failed_at=now() WHERE workspace_id=978001",
                        "ck_llm_usage_event_call_failure"));

        assertThat(accepted(
                        NativePracticeFixture.feedbackParent("dev"),
                        Stream.concat(REFUSALS.stream(), failures).toList()))
                .isEmpty();
    }

    /** A status that ends a row is final, also for a writer that uses SQL, and every other change stays possible. */
    @Test
    void shouldRefuseOnlyTheStatusChangesThatLeaveAFinalStatus() {
        var refused = new ArrayList<Refusal>();
        var allowed = new ArrayList<Refusal>();
        for (var status : STATUS_COLUMNS) {
            for (String before : status.values) {
                for (String after : status.values) {
                    var change = new Refusal(
                            status.name + " " + before + " -> " + after,
                            status.insert.replace(":status", before),
                            status.update.replace(":status", after),
                            "55000");
                    (status.leavesAFinalStatus.test(before, after) ? refused : allowed).add(change);
                }
            }
        }
        var database = NativePracticeFixture.feedbackParent("dev");

        assertThat(accepted(database, refused)).isEmpty();
        assertThat(accepted(database, allowed)).hasSameSizeAs(allowed).allMatch(line -> line.endsWith(": accepted"));
    }

    /** The columns whose last status is final, and which change leaves it. */
    private static final List<StatusColumn> STATUS_COLUMNS = List.of(
            new StatusColumn(
                    "workspace",
                    names(WorkspaceStatus.values()),
                    """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(978190,'w978190','W978190','w978190','ORG',':status')""",
                    "UPDATE workspace SET status=':status' WHERE id=978190",
                    (before, after) -> before.equals("PURGED") && !after.equals("PURGED")),
            new StatusColumn(
                    "account",
                    names(Account.Status.values()),
                    "INSERT INTO account(id,display_name,status) VALUES(978191,'Person',':status')",
                    "UPDATE account SET status=':status' WHERE id=978191",
                    (before, after) -> (before.equals("DELETED") && !after.equals("DELETED"))
                            || (before.equals("DELETING") && !after.equals("DELETING") && !after.equals("DELETED"))),
            new StatusColumn(
                    "person_data_request",
                    names(PersonDataRequest.State.values()),
                    """
                INSERT INTO person_data_request(id,state,counts_json,completed_json,created_at,expires_at,version)
                VALUES('00000000-0000-0000-0000-000000978192',':status','{}','{}',now(),now() + interval '2 days',0)""",
                    "UPDATE person_data_request SET state=':status' WHERE id='00000000-0000-0000-0000-000000978192'",
                    (before, after) -> before.equals("COMPLETE") && !after.equals("COMPLETE")),
            new StatusColumn(
                    "review",
                    names(ReviewStatus.values()),
                    """
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience,
                    status,completed_at,stop_reason)
                SELECT '00000000-0000-0000-0000-000000978193',978001,978006,'github.pull_request','ITEM','v1','REQUEST',now(),'ITEM_REVISION',
                    'PERSONAL',':status',CASE WHEN ':status' NOT IN ('QUEUED','RUNNING') THEN now() END,
                    CASE WHEN ':status' NOT IN ('QUEUED','RUNNING','COMPLETE') THEN 'EXECUTION_INCOMPLETE' END""",
                    """
                UPDATE review SET status=':status',
                    completed_at=CASE WHEN ':status' NOT IN ('QUEUED','RUNNING') THEN now() END,
                    stop_reason=CASE WHEN ':status' NOT IN ('QUEUED','RUNNING','COMPLETE') THEN 'EXECUTION_INCOMPLETE' END
                WHERE id='00000000-0000-0000-0000-000000978193'""",
                    (before, after) -> ReviewStatus.valueOf(before).isTerminal() && !before.equals(after)));

    private record StatusColumn(
            String name,
            List<String> values,
            String insert,
            String update,
            BiPredicate<String, String> leavesAFinalStatus) {}

    private static List<String> names(Enum<?>[] values) {
        return Stream.of(values).map(Enum::name).toList();
    }

    /**
     * The writes that the database accepted or refused for another reason. Deferred constraints are checked at once
     * after the rows are arranged, so a refusal that would come at commit counts too.
     */
    private static List<String> accepted(TestDatabase database, List<Refusal> writes) {
        var accepted = new ArrayList<String>();
        for (var write : writes) {
            try (var connection =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.execute("SET LOCAL hephaestus.organization_id = '978000'");
                if (!write.arrange().isEmpty()) statement.execute(write.arrange());
                statement.execute("SET CONSTRAINTS ALL IMMEDIATE");
                try {
                    int rows = statement.executeUpdate(write.refused());
                    accepted.add(write.name() + (rows == 0 ? ": changed no row" : ": accepted"));
                } catch (SQLException refusal) {
                    if (!write.by().equals(refusal.getSQLState())
                            && !String.valueOf(refusal.getMessage()).contains(write.by()))
                        accepted.add(write.name() + ": " + refusal.getMessage());
                } finally {
                    connection.rollback();
                }
            } catch (SQLException arrangement) {
                throw new IllegalStateException("Cannot arrange " + write.name(), arrangement);
            }
        }
        return accepted;
    }

    private static String permit(String band, String workspace) {
        return """
            INSERT INTO llm_call_permit(id,pool_id,worker_id,band,workspace_id,source_id,attempt,state,acquired_at,
                renewed_at,requests,tokens)
            VALUES(gen_random_uuid(),978130,'worker','%s',%s,gen_random_uuid(),0,'WAITING',now(),now(),0,0)""".formatted(band, workspace);
    }

    private static String instanceEmail(String key) {
        return """
            INSERT INTO agent_action(id,kind,lane_key,idempotency_key,delivery_key,state,payload,max_attempts,
                created_at,updated_at,next_attempt_at, wanted, seen)
            VALUES(gen_random_uuid(),'EMAIL','%1$s','%1$s','v0:email','ADMITTED','{}',3,now(),now(),now(), 'PRESENT', 'NOTHING')""".formatted(key);
    }

    /**
     * One write that the database refuses.
     *
     * @param arrange SQL that adds the rows that the write needs to the seeded ones, or nothing
     * @param refused the write
     * @param by the name of the check or key, a part of the message, or the SQLSTATE of the refusal
     */
    private record Refusal(String name, String arrange, String refused, String by) {}
}
