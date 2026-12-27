package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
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
 * <p>Each write starts from the rows of {@link NativePracticeFixture#seedFeedbackParent}, in a transaction of its own
 * that rolls back. It names the check, key, message or SQLSTATE that refuses it, so a write that fails for another
 * reason fails the test.
 */
@Tag("database")
class StoredRefusalDatabaseTest {

    private static final String REVIEW = "00000000-0000-0000-0000-000000978011";
    private static final String RESULT = "00000000-0000-0000-0000-000000978021";
    private static final String CONVERSATION = "00000000-0000-0000-0000-000000978051";
    private static final String TURN = "00000000-0000-0000-0000-000000978053";
    private static final String RUN = "00000000-0000-0000-0000-000000978058";
    private static final String SCAN = "00000000-0000-0000-0000-000000978111";

    /** A scan of repository item 978110, which has the file item 978112. */
    private static final String REPOSITORY_SCAN = """
            INSERT INTO item(id,workspace_id,kind,source_id) VALUES(978110,978001,'scm.repository',4210);
            INSERT INTO item(id,workspace_id,kind,parent_id,path) VALUES(978112,978001,'scm.file',978110,'a.ts');
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,budget_usd,
                version_kind,audience)
            VALUES('%s',978001,978110,'scm.repository','SCAN','head','REQUEST','QUEUED',now(),1,'REPOSITORY_COMMIT','OPERATIONAL');
            """.formatted(SCAN);

    private static final String MONITORED_REPOSITORY = """
            INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id)
            VALUES(978120,978001,'[]','course/repo',978120);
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

    private static final String FROZEN_ROUTE = """
            INSERT INTO mentor_request(id,account_id,kind,event_id,review_id,workspace_id,version,state,opened_at,
                deadline,owner_kind)
            VALUES('00000000-0000-0000-0000-000000978160',978003,'REVIEW',gen_random_uuid(),'%s',978001,1,'OPEN',now(),
                now(),'PERSONAL');
            INSERT INTO mentor_attempt(id,account_id,request_id,request_version,work_class,state,claims,lease_epoch,
                due_at,deadline,created_at,owner_kind,route_payer,route_model_catalog,route_model_id,
                route_connection_id,route_tier,route_price_id,route_context_window_tokens,route_max_output_tokens)
            VALUES('00000000-0000-0000-0000-000000978161',978003,'00000000-0000-0000-0000-000000978160',1,'BACKGROUND',
                'QUEUED',0,0,now(),now(),now(),'PERSONAL','PERSONAL_PURSE','INSTANCE',1,1,'CLOUD',1,32000,2048);
            """.formatted(REVIEW);

    private static final String GITLAB_REVIEW = """
            INSERT INTO identity_provider(id,type,server_url) VALUES(978170,'GITLAB','https://gitlab-978170.test');
            INSERT INTO "user"(id,native_id,provider_id,login,avatar_url,html_url,type)
            VALUES(978171,978171,978170,'reviewer','a','h','USER');
            INSERT INTO pull_request_review(id,native_id,provider_id,author_id,state,is_dismissed)
            VALUES(978172,978172,978170,978171,'COMMENTED',false);
            """;

    private static final String REVIEW_SETUP = """
            INSERT INTO review_setup(id,workspace_id,name,item_kind,audience,evidence_slots,enabled,created_at)
            VALUES('00000000-0000-0000-0000-000000978031',978001,'Weekly review','scm.pull_request','OPERATIONAL','[]',
                true,now());
            """;

    private static final String MENTORING_PLAN_VERSION = """
            INSERT INTO mentoring_plan(id,workspace_id,draft,revision,audience,created_at,updated_at)
            VALUES('00000000-0000-0000-0000-000000978190',978001,'{}',1,'WORKSPACE',now(),now());
            INSERT INTO mentoring_plan_version(plan_id,number,workspace_id,document,published_at)
            VALUES('00000000-0000-0000-0000-000000978190',1,978001,'{}',now());
            """;

    private static final List<Refusal> REFUSALS = List.of(
            new Refusal(
                    "a finished turn whose run still holds its lease",
                    "",
                    "UPDATE conversation_turn SET status='DONE' WHERE id='" + TURN + "'",
                    "needs a run that agrees"),
            new Refusal(
                    "a completed run of a turn that stopped",
                    "UPDATE conversation_turn SET status='STOPPED' WHERE id='" + TURN + "'",
                    "UPDATE agent_run SET state='ENDED',leased_until=NULL,stop_reason='COMPLETED',ended_at=now() WHERE id='"
                            + RUN + "'",
                    "a turn that did not complete cannot have a completed run"),
            new Refusal(
                    "a system turn on the run of a person's turn",
                    "",
                    "UPDATE conversation_turn SET surface='SYSTEM' WHERE id='" + TURN + "'",
                    "a conversation turn needs its conversation run kind"),
            new Refusal(
                    "a running review job whose run still waits",
                    """
                    INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state)
                    VALUES('00000000-0000-0000-0000-000000978181',978001,'REVIEW','BATCH','review:refusal','QUEUED')""",
                    """
                    INSERT INTO review_job(id,review_id,workspace_id,status,input,config_snapshot,trace_id,submitted_at,
                        started_at,run_id)
                    VALUES(gen_random_uuid(),'%s',978001,'RUNNING','{}','{}',repeat('f',32),now(),now(),
                        '00000000-0000-0000-0000-000000978181')""".formatted(REVIEW),
                    "needs a run that agrees"),
            new Refusal(
                    "a conversation entry of another account than its conversation",
                    "",
                    """
                    INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,
                        created_at)
                    VALUES(gen_random_uuid(),978001,'%s',978007,2,'ANSWER','APP','Foreign.',now())""".formatted(CONVERSATION),
                    "sfk_conversation_entry_conversation"),
            new Refusal(
                    "a second question on one conversation turn",
                    question(2),
                    question(3),
                    "ux_conversation_turn_stimulus"),
            new Refusal(
                    "a conversation turn of another account than its conversation",
                    """
                    INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,stop_reason,ended_at)
                    VALUES('00000000-0000-0000-0000-000000978182',978001,'TURN','INTERACTIVE','conversation:%s','ENDED',
                        'COMPLETED',now())""".formatted(CONVERSATION),
                    """
                    INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,
                        run_id,created_at)
                    VALUES(gen_random_uuid(),978001,'%s',978007,'foreign','DONE','APP',
                        '00000000-0000-0000-0000-000000978182',now())""".formatted(CONVERSATION),
                    "sfk_conversation_turn_conversation"),
            new Refusal(
                    "a second prune boundary of the privacy journal",
                    "",
                    "INSERT INTO privacy_journal_prune_floor(id,pruned_before) VALUES(2,now())",
                    "ck_privacy_journal_prune_floor_singleton"),
            new Refusal(
                    "a practice of a review at a level that is neither the item nor its members",
                    REPOSITORY_SCAN,
                    reviewPractice("FILE"),
                    "ck_review_practice_level"),
            new Refusal(
                    "a file of the repository for a practice that reviews the repository itself",
                    REPOSITORY_SCAN + reviewPractice("ITEM") + ';' + reviewItem(978110, "head"),
                    reviewItem(978112, "file-a"),
                    "outside review scope"),
            new Refusal(
                    "a repository that is visible to the workspace without a proof",
                    MONITORED_REPOSITORY,
                    """
                    UPDATE repository_to_monitor
                    SET visibility_class='WORKSPACE',proof_connection_id=1,proof_access_generation=1 WHERE id=978120""",
                    "ck_repository_to_monitor_readers_proof"),
            new Refusal(
                    "a proven repository with the reason of a failed proof",
                    MONITORED_REPOSITORY,
                    "UPDATE repository_to_monitor SET proof_state='PROVEN',proof_reason='RATE_LIMITED' WHERE id=978120",
                    "ck_repository_to_monitor_readers_proof"),
            new Refusal(
                    "a proof of repository access without the access that gave it",
                    MONITORED_REPOSITORY,
                    """
                    UPDATE repository_to_monitor
                    SET visibility_class='RESTRICTED',proof_state='PROVEN',proof_reason='READERS_LISTED' WHERE id=978120""",
                    "ck_repository_to_monitor_proof_key"),
            new Refusal(
                    "a reader of a repository that another workspace monitors",
                    MONITORED_REPOSITORY
                            + "INSERT INTO identity_provider(id,type,server_url)"
                            + " VALUES(978121,'GITHUB','https://github-978121.test')",
                    """
                    INSERT INTO resource_reader(workspace_id,repository_to_monitor_id,provider_id,reader_native_id)
                    VALUES(978002,978120,978121,1)""",
                    "fk_resource_reader_repository_to_monitor"),
            new Refusal(
                    "a second monitor of one repository name in a workspace",
                    MONITORED_REPOSITORY,
                    """
                    INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id)
                    VALUES(978122,978001,'[]','course/repo',978122)""",
                    "uk_repository_to_monitor_workspace_name"),
            new Refusal(
                    "a frozen model route that names no catalog",
                    FROZEN_ROUTE,
                    "UPDATE mentor_attempt SET route_model_catalog=NULL WHERE account_id=978003",
                    "ck_mentor_attempt_route_model_catalog_set"),
            new Refusal(
                    "a workspace model that the personal purse pays",
                    FROZEN_ROUTE,
                    "UPDATE mentor_attempt SET route_model_catalog='WORKSPACE' WHERE account_id=978003",
                    "ck_mentor_attempt_route_purse_catalog"),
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
                    "a kept answer on a composer part that served none",
                    "",
                    """
                    INSERT INTO composer_transcript_part(id,workspace_id,run_id,lease_epoch,kind,digest,answer)
                    VALUES(gen_random_uuid(),978001,'%s',1,'REPLY','d','{}')""".formatted(RUN),
                    "ck_composer_transcript_part_answer"),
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
                    "a catalog key in the domain of the workspace's own practices",
                    "",
                    practiceVersion("local/verify"),
                    "ck_practice_version_identity"),
            new Refusal(
                    "a review that changes its lineage",
                    REVIEW_SETUP,
                    "UPDATE review SET lineage_setup_id='00000000-0000-0000-0000-000000978031' WHERE id='" + REVIEW
                            + "'",
                    "its lineage"),
            new Refusal(
                    "a result that changes its lineage",
                    "",
                    "UPDATE result SET lineage_setup_id=gen_random_uuid() WHERE id='" + RESULT + "'",
                    "result facts are immutable"),
            new Refusal(
                    "a result with another lineage than its review",
                    REVIEW_SETUP,
                    """
                    INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_path,item_version,
                        person_account_id,lineage_setup_id,outcome,summary,coverage,recorded_at)
                    SELECT gen_random_uuid(),workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_path,item_version,
                        978007,'00000000-0000-0000-0000-000000978031',outcome,summary,coverage,recorded_at
                    FROM result WHERE id='%s'""".formatted(RESULT),
                    "a result takes the lineage of its review"),
            new Refusal(
                    "a GitLab review without its author",
                    GITLAB_REVIEW,
                    "UPDATE pull_request_review SET author_id=NULL WHERE id=978172",
                    "requires a resolved author"),
            new Refusal("a new GitLab review without an author", GITLAB_REVIEW, """
                    INSERT INTO pull_request_review(id,native_id,provider_id,state,is_dismissed)
                    VALUES(978173,978173,978170,'COMMENTED',false)""", "requires a resolved author"),
            new Refusal(
                    "a changed version of a Mentoring Plan",
                    MENTORING_PLAN_VERSION,
                    "UPDATE mentoring_plan_version SET document='{\"name\":\"Other\"}' WHERE workspace_id=978001",
                    "a published plan version never changes"),
            new Refusal(
                    "a second contact of a Mentoring Plan",
                    MENTORING_PLAN_VERSION + """
                    INSERT INTO account(id,display_name,status) VALUES(978192,'Ada','ACTIVE'),(978193,'Bo','ACTIVE');
                    INSERT INTO mentoring_plan_person(plan_id,role,account_id,workspace_id,created_at)
                    VALUES('00000000-0000-0000-0000-000000978190','CONTACT',978192,978001,now());
                    """,
                    """
                    INSERT INTO mentoring_plan_person(plan_id,role,account_id,workspace_id,created_at)
                    VALUES('00000000-0000-0000-0000-000000978190','CONTACT',978193,978001,now())""",
                    "uk_mentoring_plan_person_one"));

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
                        seeded("stored_refusals"),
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
        var database = seeded("final_statuses");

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
                SELECT '00000000-0000-0000-0000-000000978193',978001,978006,'scm.pull_request','ITEM','v1','REQUEST',now(),'ITEM_REVISION',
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

    private static TestDatabase seeded(String name) {
        var database = PostgreSQLTestContainer.createMigratedDatabase(name);
        NativePracticeFixture.seedFeedbackParent(database);
        return database;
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

    private static String reviewPractice(String level) {
        return """
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level)
            VALUES('%s',978001,978004,978005,'READY','%s')""".formatted(SCAN, level);
    }

    private static String reviewItem(long item, String version) {
        return """
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version)
            SELECT '%s',978001,978004,id,kind,path,'%s' FROM item WHERE workspace_id=978001 AND id=%d""".formatted(SCAN, version, item);
    }

    private static String permit(String band, String workspace) {
        return """
            INSERT INTO llm_call_permit(id,pool_id,worker_id,band,workspace_id,source_id,attempt,state,acquired_at,
                renewed_at,requests,tokens)
            VALUES(gen_random_uuid(),978130,'worker','%s',%s,gen_random_uuid(),0,'WAITING',now(),now(),0,0)""".formatted(band, workspace);
    }

    private static String question(int seq) {
        return """
            INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,turn_id,
                created_at)
            VALUES(gen_random_uuid(),978001,'%s',978003,%d,'USER','APP','Why?','%s',now())""".formatted(CONVERSATION, seq, TURN);
    }

    private static String instanceEmail(String key) {
        return """
            INSERT INTO agent_action(id,kind,lane_key,idempotency_key,delivery_key,state,payload,max_attempts,
                created_at,updated_at,next_attempt_at, wanted, seen)
            VALUES(gen_random_uuid(),'EMAIL','%1$s','%1$s','v0:email','ADMITTED','{}',3,now(),now(),now(), 'PRESENT', 'NOTHING')""".formatted(key);
    }

    private static String practiceVersion(String identity) {
        return """
            INSERT INTO practice_version(id,workspace_id,practice_id,number,definition,identity_key,comparability_class)
            SELECT 978009,workspace_id,practice_id,2,definition,'%s',comparability_class
            FROM practice_version WHERE id=978005""".formatted(identity);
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
