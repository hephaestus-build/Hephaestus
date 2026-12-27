package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every state change that the server makes on a stored row is legal for the database: no check, trigger or key that a
 * migration adds refuses it. A pull request that adds stored states registers each of its transitions here, and each one
 * must change the row it arranged into the declared target state. Where a trigger decides a part of the target state, as
 * for the profile of an erased person, the target state proves the trigger. {@link StoredRefusalDatabaseTest} holds the
 * writes that the database must refuse.
 */
@Tag("database")
class StoredTransitionQualificationTest {

    private static final String MONITORED_REPOSITORY = """
            INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(997112,'w997112','W997112','w997112','ORG','ACTIVE');
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,server_url,origin,github_installation_id,config)
                VALUES(997112,997112,'GITHUB','997112','ACTIVE','https://github.com','https://github.com',997112,
                    '{"mode":"GITHUB_APP","enabledStreams":[]}');
            INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id)
                VALUES(997112,997112,'[]','repo/w997112',997112);
            """;

    /** An erased GitHub person whose provider row still has its profile. */
    private static final String RESTRICTED_PROFILE = """
            INSERT INTO identity_provider(id,type,server_url) VALUES(997120,'GITHUB','https://github-997120.test');
            INSERT INTO "user"(id,native_id,provider_id,login,name,email,avatar_url,html_url,type)
                VALUES(997120,997120,997120,'real-login','Real Name','real@example.com','a','h','USER');
            INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)
                VALUES(gen_random_uuid(),997120,'997120','','ERASED');
            """;

    /** The profile of provider row 997120. A null is not an empty value here. */
    private static final String PROFILE = """
            SELECT (login,name,email,avatar_url,html_url)::text = '(%s)' FROM "user" WHERE id = 997120""";

    /** The selection of an erasure step that names each person with a conversation in workspace 978001. */
    private static final String SELECTED_CONVERSATIONS = """
            {"conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":"978001","broad":"true",\
            "outline_sources":"[]","sandbox_ids":"[]"}}]}}""";

    private static final String BROWSER_TOKEN = """
            INSERT INTO account(id,display_name) VALUES(997121,'Browser owner'),(997122,'Other account');
            INSERT INTO issued_jwt(jti,account_id,issued_at,expires_at)
                VALUES('00000000-0000-4000-8000-000000997121',997121,now(),now() + interval '1 hour')""";

    /** Two composer runs' served answers: two epochs of the compose run 997123, and the review run 997124. */
    private static final String SERVED_ANSWERS = """
            INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(997123,'w997123','W997123','w997123','ORG','ACTIVE');
            INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,leased_until,started_at)
                VALUES('00000000-0000-4000-8000-000000997123',997123,'REVIEW_COMPOSE','BATCH','compose:997123','LEASED',0,2,
                        now() + interval '1 minute',now()),
                    ('00000000-0000-4000-8000-000000997124',997123,'REVIEW','BATCH','review:997124','LEASED',0,2,
                        now() + interval '1 minute',now());
            INSERT INTO composer_transcript_part(id,workspace_id,run_id,lease_epoch,kind,digest,answer)
                VALUES(gen_random_uuid(),997123,'00000000-0000-4000-8000-000000997123',1,'SERVED','earlier epoch','{}'),
                    (gen_random_uuid(),997123,'00000000-0000-4000-8000-000000997123',2,'SERVED','ended epoch','{}'),
                    (gen_random_uuid(),997123,'00000000-0000-4000-8000-000000997124',2,'SERVED','other kind','{}')""";

    /**
     * The registered transitions. Each one arranges a row in its source state, moves it to its target state, and
     * proves that the row reached it.
     */
    static final List<StoredTransition> TRANSITIONS = List.of(
            new StoredTransition(
                    "workspace authority_generation 0 -> 1 when a membership ends (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997101,'w997101','W997101','w997101','ORG','ACTIVE');
                    INSERT INTO account(id,display_name) VALUES(997101,'Leaving member');
                    INSERT INTO membership(workspace_id,account_id,role) VALUES(997101,997101,'MEMBER')""",
                    "DELETE FROM membership WHERE workspace_id = 997101 AND account_id = 997101",
                    "SELECT authority_generation = 1 FROM workspace WHERE id = 997101"),
            new StoredTransition(
                    "workspace ACTIVE -> SUSPENDED raises authority_generation 0 -> 1 (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997104,'w997104','W997104','w997104','ORG','ACTIVE')""",
                    "UPDATE workspace SET status = 'SUSPENDED' WHERE id = 997104",
                    "SELECT status = 'SUSPENDED' AND authority_generation = 1 FROM workspace WHERE id = 997104"),
            new StoredTransition(
                    "account ACTIVE -> BLOCKED raises authority_generation 0 -> 1 (ADR 0134)",
                    "INSERT INTO account(id,display_name,status) VALUES(997105,'Blocked person','ACTIVE')",
                    "UPDATE account SET status = 'BLOCKED' WHERE id = 997105",
                    "SELECT status = 'BLOCKED' AND authority_generation = 1 FROM account WHERE id = 997105"),
            new StoredTransition(
                    "connection authorization_generation 1 -> 2 when it is reconnected (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997106,'w997106','W997106','w997106','ORG','ACTIVE');
                    INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,origin,provider_team_id,config)
                        VALUES(997106,997106,'SLACK','T997106','ACTIVE','https://slack.com','T997106','{"mode":"SLACK"}')""",
                    "UPDATE connection SET lifecycle_generation = lifecycle_generation + 1 WHERE id = 997106",
                    "SELECT authorization_generation = 2 FROM connection WHERE id = 997106"),
            new StoredTransition(
                    "account authority_generation 0 -> 1 when an identity is unlinked (ADR 0134)",
                    """
                    INSERT INTO account(id,display_name,status) VALUES(997107,'Unlinked person','ACTIVE');
                    INSERT INTO identity_provider(id,type,server_url) VALUES(997107,'SLACK','https://slack-997107.test');
                    INSERT INTO identity(id,account_id,provider_id,provider_user_key,provider_team_id,linked_via)
                        VALUES(997107,997107,997107,'U997107','T997107','MANUAL')""",
                    "UPDATE identity SET disabled_at = now() WHERE id = 997107",
                    "SELECT authority_generation = 1 FROM account WHERE id = 997107"),
            new StoredTransition(
                    "account authority_generation 0 -> 1 when its membership ends (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997108,'w997108','W997108','w997108','ORG','ACTIVE');
                    INSERT INTO account(id,display_name,status) VALUES(997108,'Leaving person','ACTIVE');
                    INSERT INTO membership(workspace_id,account_id,role) VALUES(997108,997108,'MEMBER')""",
                    "UPDATE membership SET left_at = now() WHERE workspace_id = 997108 AND account_id = 997108",
                    "SELECT authority_generation = 1 FROM account WHERE id = 997108"),
            new StoredTransition(
                    "connection authorization_generation 1 -> 2 when its workspace is suspended (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997109,'w997109','W997109','w997109','ORG','ACTIVE');
                    INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,origin,provider_team_id,config)
                        VALUES(997109,997109,'SLACK','T997109','ACTIVE','https://slack.com','T997109','{"mode":"SLACK"}')""",
                    "UPDATE workspace SET status = 'SUSPENDED' WHERE id = 997109",
                    "SELECT authorization_generation = 2 FROM connection WHERE id = 997109"),
            new StoredTransition("agent_run LEASED -> ENDED AUTHORITY_CHANGED (ADR 0134)", """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997102,'w997102','W997102','w997102','ORG','ACTIVE');
                    INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,
                        leased_until,available_at,created_at,started_at)
                        VALUES('00000000-0000-4000-8000-000000997102',997102,'TURN','INTERACTIVE',
                            'conversation:997102','LEASED',0,1,now() + interval '1 minute',now(),now(),now())""", """
                    UPDATE agent_run SET state = 'ENDED', leased_until = NULL, stop_reason = 'AUTHORITY_CHANGED',
                        ended_at = clock_timestamp()
                    WHERE id = '00000000-0000-4000-8000-000000997102' AND lease_epoch = 1 AND state = 'LEASED'""", """
                    SELECT state = 'ENDED' AND stop_reason = 'AUTHORITY_CHANGED'
                    FROM agent_run WHERE id = '00000000-0000-4000-8000-000000997102'"""),
            new StoredTransition("review -> CANCELLED AUTHORITY_CHANGED (ADR 0134)", """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997103,'w997103','W997103','w997103','ORG','ACTIVE');
                    INSERT INTO item(id,workspace_id,kind,source_id) VALUES(997103,997103,'test.item',997103);
                    INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience)
                        VALUES('00000000-0000-4000-8000-000000997103',997103,997103,'test.item','ITEM','test:1','REQUEST',now(),
                        'ITEM_REVISION','PERSONAL')""", """
                    UPDATE review SET status = 'CANCELLED', stop_reason = 'AUTHORITY_CHANGED', completed_at = now()
                    WHERE id = '00000000-0000-4000-8000-000000997103'""", """
                    SELECT status = 'CANCELLED' AND stop_reason = 'AUTHORITY_CHANGED'
                    FROM review WHERE id = '00000000-0000-4000-8000-000000997103'"""),
            new StoredTransition(
                    "repository_to_monitor UNPROVEN PENDING -> RESTRICTED PROVEN READERS_LISTED (#4906)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997110,'w997110','W997110','w997110','ORG','ACTIVE');
                    INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id,
                            proof_connection_id,proof_access_generation)
                        VALUES(997110,997110,'[]','course/w997110',997110,997110,1)""",
                    """
                    UPDATE repository_to_monitor
                    SET proof_generation = proof_generation + 1, readers_synced_at = statement_timestamp(),
                        visibility_class = 'RESTRICTED', proof_state = 'PROVEN', proof_reason = 'READERS_LISTED'
                    WHERE id = 997110 AND workspace_id = 997110""",
                    """
                    SELECT visibility_class = 'RESTRICTED' AND proof_state = 'PROVEN' AND proof_reason = 'READERS_LISTED'
                    FROM repository_to_monitor WHERE id = 997110"""),
            new StoredTransition(
                    "repository_to_monitor RESTRICTED PROVEN -> UNPROVEN FAILED READERS_NOT_LISTABLE drops its readers (#4906)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997111,'w997111','W997111','w997111','ORG','ACTIVE');
                    INSERT INTO identity_provider(id,type,server_url) VALUES(997111,'GITHUB','https://github-997111.test');
                    INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id,
                            visibility_class,proof_state,proof_reason,readers_synced_at,proof_connection_id,proof_access_generation)
                        VALUES(997111,997111,'[]','course/w997111',997111,'RESTRICTED','PROVEN','READERS_LISTED',now(),997111,1);
                    INSERT INTO resource_reader(workspace_id,repository_to_monitor_id,provider_id,reader_native_id)
                        VALUES(997111,997111,997111,1)""",
                    """
                    UPDATE repository_to_monitor
                    SET proof_generation = proof_generation + 1,
                        visibility_class = 'UNPROVEN', proof_state = 'FAILED', proof_reason = 'READERS_NOT_LISTABLE'
                    WHERE id = 997111 AND workspace_id = 997111""",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED'
                        AND proof_reason = 'READERS_NOT_LISTABLE'
                        AND NOT EXISTS (SELECT 1 FROM resource_reader WHERE repository_to_monitor_id = 997111)
                    FROM repository_to_monitor WHERE id = 997111"""),
            new StoredTransition(
                    "repository_to_monitor PENDING -> FAILED CREDENTIAL_REVOKED",
                    MONITORED_REPOSITORY,
                    "UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED' AND proof_reason = 'CREDENTIAL_REVOKED'
                    FROM repository_proof WHERE monitor_id = 997112"""),
            new StoredTransition(
                    "a new repository_to_monitor starts as FAILED only where the connection has a problem that stops the sync",
                    MONITORED_REPOSITORY + """
                        UPDATE connection SET problems = '{"CREDENTIAL_REFUSED":{"revision":1}}' WHERE id = 997112;
                        INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                            VALUES(997113,'w997113','W997113','w997113','ORG','ACTIVE')\
                        """,
                    """
                    INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id)
                        VALUES(997113,997112,'[]','course/w997113',997113),(997114,997113,'[]','course/w997113',997113)""",
                    """
                    SELECT array_agg(proof_state || ' ' || proof_reason ORDER BY monitor_id)
                        = ARRAY['FAILED CREDENTIAL_REVOKED', 'PENDING AWAITING_READERS']
                    FROM repository_proof WHERE monitor_id IN (997113,997114)"""),
            new StoredTransition(
                    "repository_to_monitor PENDING -> FAILED PROVIDER_SUSPENDED",
                    MONITORED_REPOSITORY,
                    "UPDATE connection SET problems = '{\"PROVIDER_SUSPENDED\":{\"revision\":1}}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED' AND proof_reason = 'PROVIDER_SUSPENDED'
                    FROM repository_proof WHERE monitor_id = 997112"""),
            new StoredTransition(
                    "repository_to_monitor FAILED -> PENDING after repair",
                    MONITORED_REPOSITORY
                            + "UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE id ="
                            + " 997112",
                    "UPDATE connection SET problems = '{}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'PENDING' AND proof_reason = 'AWAITING_READERS'
                    FROM repository_proof WHERE monitor_id = 997112"""),
            new StoredTransition(
                    "repository_to_monitor FAILED CREDENTIAL_REVOKED -> FAILED RESOURCE_UNAVAILABLE after repair",
                    MONITORED_REPOSITORY + """
                        UPDATE repository_to_monitor SET unavailable_since = now(),
                            unavailable_retry_at = now() + interval '1 day',
                            proof_state = 'FAILED', proof_reason = 'RESOURCE_UNAVAILABLE' WHERE id = 997112;
                        UPDATE connection SET problems = '{"CREDENTIAL_REFUSED":{"revision":1}}' WHERE id = 997112\
                        """,
                    "UPDATE connection SET problems = '{}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED' AND proof_reason = 'RESOURCE_UNAVAILABLE'
                        AND (SELECT unavailable_retry_at = now() + interval '1 day'
                             FROM repository_to_monitor WHERE id = monitor_id)
                    FROM repository_proof WHERE monitor_id = 997112"""),
            new StoredTransition(
                    "the profile of an erased person keeps its values when a sync writes new ones (#6185)",
                    RESTRICTED_PROFILE,
                    """
                    UPDATE "user" SET login = 'new-login', name = 'New Name', email = 'new@example.com', avatar_url = 'b',
                        html_url = 'c' WHERE id = 997120""",
                    PROFILE.formatted("real-login,\"Real Name\",real@example.com,a,h")),
            new StoredTransition(
                    "an erasure step clears a part of a profile (#6185)",
                    RESTRICTED_PROFILE,
                    """
                    UPDATE "user" SET name = NULL, avatar_url = NULL WHERE id = 997120""",
                    PROFILE.formatted("real-login,,real@example.com,,h")),
            new StoredTransition(
                    "an erasure step sets the tombstone of a profile (#6185)",
                    RESTRICTED_PROFILE,
                    """
                    UPDATE "user" SET login = 'erased:' || id, name = NULL, email = NULL, avatar_url = NULL, html_url = ''
                    WHERE id = 997120""",
                    PROFILE.formatted("erased:997120,,,,\"\"")),
            new StoredTransition(
                    "a login conflict renames an erased person to the placeholder of the row (#6185)",
                    RESTRICTED_PROFILE,
                    """
                    UPDATE "user" SET login = 'RENAMED_' || id WHERE id = 997120""",
                    PROFILE.formatted("RENAMED_997120,\"Real Name\",real@example.com,a,h")),
            new StoredTransition(
                    "an erased person keeps the login when a rename uses the placeholder of another row (#6185)",
                    RESTRICTED_PROFILE,
                    """
                    UPDATE "user" SET login = 'RENAMED_1' WHERE id = 997120""",
                    PROFILE.formatted("real-login,\"Real Name\",real@example.com,a,h")),
            new StoredTransition(
                    "the tombstone of an erased person stays when a login conflict renames it (#6185)",
                    RESTRICTED_PROFILE + "UPDATE \"user\" SET login = 'erased:' || id WHERE id = 997120",
                    """
                    UPDATE "user" SET login = 'RENAMED_' || id WHERE id = 997120""",
                    PROFILE.formatted("erased:997120,\"Real Name\",real@example.com,a,h")),
            new StoredTransition(
                    "a new provider row of an erased person starts as the tombstone (#6185)",
                    RESTRICTED_PROFILE + "DELETE FROM \"user\" WHERE id = 997120",
                    """
                    INSERT INTO "user"(id,native_id,provider_id,login,name,email,avatar_url,html_url,type)
                        VALUES(997120,997120,997120,'real-login','Real Name','real@example.com','a','h','USER')""",
                    PROFILE.formatted("erased:997120,,,\"\",\"\"")),
            new StoredTransition(
                    "a person without an erasure gets every new value of a sync (#6185)",
                    RESTRICTED_PROFILE + "DELETE FROM identity_restriction WHERE provider_id = 997120",
                    """
                    UPDATE "user" SET login = 'new-login', name = 'New Name', avatar_url = NULL WHERE id = 997120""",
                    PROFILE.formatted("new-login,\"New Name\",real@example.com,,h")),
            new StoredTransition(
                    "a renewed browser token stays in the session of its predecessor", BROWSER_TOKEN, """
                    INSERT INTO issued_jwt(jti,account_id,issued_at,expires_at,predecessor_jti)
                        VALUES('00000000-0000-4000-8000-000000997122',997121,now(),now() + interval '1 hour',
                            '00000000-0000-4000-8000-000000997121')""", """
                    SELECT browser_session_id = '00000000-0000-4000-8000-000000997121'
                    FROM issued_jwt WHERE jti = '00000000-0000-4000-8000-000000997122'"""),
            new StoredTransition(
                    "a browser token that names the token of another account starts its own session",
                    BROWSER_TOKEN,
                    """
                    INSERT INTO issued_jwt(jti,account_id,issued_at,expires_at,predecessor_jti)
                        VALUES('00000000-0000-4000-8000-000000997122',997122,now(),now() + interval '1 hour',
                            '00000000-0000-4000-8000-000000997121')""",
                    """
                    SELECT browser_session_id = jti
                    FROM issued_jwt WHERE jti = '00000000-0000-4000-8000-000000997122'"""),
            new StoredTransition(
                    "the end of a compose claim clears the answers of its epoch only", SERVED_ANSWERS, """
                    UPDATE agent_run SET state = 'QUEUED', leased_until = NULL WHERE workspace_id = 997123""", """
                    SELECT string_agg(digest, ',' ORDER BY digest) FILTER (WHERE answer IS NULL) = 'ended epoch'
                    FROM composer_transcript_part WHERE workspace_id = 997123"""),
            new StoredTransition("the entries and turns of a conversation follow its account", "SELECT 1", """
                    UPDATE conversation SET account_id = 978007 WHERE id = '00000000-0000-0000-0000-000000978051'""", """
                    SELECT (SELECT account_id FROM conversation_entry WHERE conversation_id = c.id) = 978007
                        AND (SELECT account_id FROM conversation_turn WHERE conversation_id = c.id) = 978007
                    FROM conversation c WHERE c.id = '00000000-0000-0000-0000-000000978051'"""),
            new StoredTransition(
                    "the open result of a review setup ends when the setup is deleted, and no other (ADR 0085)",
                    """
                    INSERT INTO review_setup(id,workspace_id,name,item_kind,audience,evidence_slots,enabled,created_at)
                        VALUES('00000000-0000-0000-0000-000000978031',978001,'Weekly review','scm.pull_request','PERSONAL',
                            '[]',true,now());
                    INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,version_kind,
                            audience,setup_id,lineage_setup_id)
                        SELECT '00000000-0000-0000-0000-000000978012',workspace_id,item_id,item_kind,kind,item_version,origin,status,
                            ordered_at,version_kind,audience,'00000000-0000-0000-0000-000000978031',
                            '00000000-0000-0000-0000-000000978031'
                        FROM review WHERE id = '00000000-0000-0000-0000-000000978011';
                    INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level)
                        VALUES('00000000-0000-0000-0000-000000978012',978001,978004,978005,'READY','ITEM');
                    INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version)
                        VALUES('00000000-0000-0000-0000-000000978012',978001,978004,978006,'scm.pull_request',NULL,'native-v1');
                    INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_path,item_version,
                            person_account_id,lineage_setup_id,outcome,summary,coverage,recorded_at)
                        SELECT '00000000-0000-0000-0000-000000978022',workspace_id,
                            '00000000-0000-0000-0000-000000978012',practice_id,practice_version_id,item_id,item_kind,item_path,item_version,
                            person_account_id,'00000000-0000-0000-0000-000000978031',outcome,summary,coverage,recorded_at
                        FROM result WHERE id = '00000000-0000-0000-0000-000000978021'""",
                    "DELETE FROM review_setup WHERE id = '00000000-0000-0000-0000-000000978031'",
                    """
                    SELECT string_agg(coalesce(end_reason, 'OPEN'), ',' ORDER BY id) = 'OPEN,SETUP_REMOVED'
                    FROM result WHERE workspace_id = 978001"""),
            new StoredTransition(
                    "a stopped erasure that selects more expires the ready export of a person whom it now names",
                    stoppedErasure("{}"),
                    "UPDATE person_data_request SET selections_json = '" + SELECTED_CONVERSATIONS
                            + "' WHERE id = '00000000-0000-0000-0000-000000978091'",
                    "SELECT status = 'EXPIRED' AND payload IS NULL FROM account_export WHERE account_id = 978003"),
            new StoredTransition(
                    "a stopped erasure that writes the same selection expires no export",
                    stoppedErasure(SELECTED_CONVERSATIONS),
                    """
                    UPDATE person_data_request SET selections_json = selections_json
                    WHERE id = '00000000-0000-0000-0000-000000978091'""",
                    "SELECT status = 'READY' FROM account_export WHERE account_id = 978003"),
            new StoredTransition(
                    "the coverage of a reply goes with the request that it answered",
                    """
                    INSERT INTO mentor_request(id,account_id,kind,event_id,review_id,workspace_id,version,state,opened_at,
                            deadline,owner_kind)
                        VALUES('00000000-0000-0000-0000-000000978061',978003,'REVIEW',gen_random_uuid(),
                            '00000000-0000-0000-0000-000000978011',978001,1,'OPEN',now(),now(),'PERSONAL');
                    INSERT INTO reply_coverage(workspace_id,source_key,account_id,request_id,delivery_key)
                        VALUES(978001,'thread',978003,'00000000-0000-0000-0000-000000978061','reply')""",
                    "DELETE FROM mentor_request WHERE id = '00000000-0000-0000-0000-000000978061'",
                    "SELECT count(*) = 0 FROM reply_coverage WHERE workspace_id = 978001"),
            new StoredTransition(
                    "agent_action uncertainty_resolution unset -> FOUND",
                    """
                    INSERT INTO agent_action(id,workspace_id,kind,operation,lane_key,idempotency_key,delivery_key,state,attempts,
                            max_attempts,write_started_at,stop_reason,ended_at,created_at,updated_at,next_attempt_at, wanted, seen)
                        VALUES(gen_random_uuid(),978001,'WORK_COMMENT','POST','work-target:978001:github:123#31',
                            'proof-action','work:v1:proof-action','UNCERTAIN',1,3,now(),'WRITE_UNCONFIRMED',now(),now(),
                            now(),now(), 'PRESENT', 'UNKNOWN')""",
                    "UPDATE agent_action SET uncertainty_resolution = 'FOUND' WHERE workspace_id = 978001",
                    """
                    SELECT state = 'UNCERTAIN' AND uncertainty_resolution = 'FOUND'
                    FROM agent_action WHERE workspace_id = 978001"""),
            new StoredTransition("agent_action EXECUTING PRESENT -> EXECUTING NOT_SENT", """
                    INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,attempts,
                            max_attempts,lease_epoch,leased_until,created_at,updated_at,next_attempt_at,wanted,seen)
                        VALUES(gen_random_uuid(),978001,'MENTOR_EFFECT','stops','stops','v0:stops','EXECUTING','{}',1,3,1,
                            now() + interval '1 minute',now(),now(),now(),'PRESENT','NOTHING')""", """
                    UPDATE agent_action SET wanted='NOT_SENT',updated_at=now() WHERE workspace_id = 978001""", """
                    SELECT state = 'EXECUTING' AND wanted = 'NOT_SENT'
                    FROM agent_action WHERE workspace_id = 978001"""),
            new StoredTransition("agent_action EXECUTING NOT_SENT -> CANCELLED WITHDRAWN", """
                    INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,attempts,
                            max_attempts,lease_epoch,leased_until,created_at,updated_at,next_attempt_at,wanted,seen)
                        VALUES(gen_random_uuid(),978001,'MENTOR_EFFECT','stopped','stopped','v0:stopped','EXECUTING','{}',1,3,
                            1,now() + interval '1 minute',now(),now(),now(),'NOT_SENT','NOTHING')""", """
                    UPDATE agent_action SET state='CANCELLED',stop_reason='WITHDRAWN',payload=NULL,leased_until=NULL,
                        ended_at=clock_timestamp(),updated_at=clock_timestamp() WHERE workspace_id = 978001""", """
                    SELECT state = 'CANCELLED' AND wanted = 'NOT_SENT'
                    FROM agent_action WHERE workspace_id = 978001"""),
            new StoredTransition("agent_action UNCERTAIN -> ADMITTED as a new revision", """
                    INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,attempts,
                            max_attempts,write_started_at,stop_reason,ended_at,created_at,updated_at,next_attempt_at,wanted,seen)
                        VALUES(gen_random_uuid(),978001,'MENTOR_EFFECT','notice','notice','v0:notice','UNCERTAIN',3,3,
                            now(),'WRITE_UNCONFIRMED',now(),now(),now(),now(),'PRESENT','UNKNOWN')""", """
                    UPDATE agent_action SET state='ADMITTED',wanted_revision=wanted_revision+1,payload='{}',attempts=0,
                        write_started_at=NULL,stop_reason=NULL,ended_at=NULL WHERE workspace_id = 978001""", """
                    SELECT state = 'ADMITTED' AND wanted_revision = 2 AND seen = 'UNKNOWN'
                    FROM agent_action WHERE workspace_id = 978001"""),
            new StoredTransition(
                    "agent_action of a report's issue DONE and wanted -> ADMITTED as its removal", """
                    INSERT INTO agent_action(id,kind,lane_key,idempotency_key,delivery_key,state,attempts,max_attempts,
                            stop_reason,ended_at,created_at,updated_at,next_attempt_at,wanted,seen,readback_ref)
                        VALUES(gen_random_uuid(),'FILE_ISSUE','file_issue:978071','issue:978071','v0:issue:978071','DONE',
                            1,5,'COMPLETED',now(),now(),now(),now(),'PRESENT','PRESENT','{}')""", """
                    UPDATE agent_action SET state='ADMITTED',wanted='GONE',wanted_revision=wanted_revision+1,
                        lane_key='file_issue:978071:978071',payload='{}',attempts=0,stop_reason=NULL,ended_at=NULL,
                        expires_at=now() + interval '30 days'
                    WHERE idempotency_key = 'issue:978071'""", """
                    SELECT state = 'ADMITTED' AND wanted = 'GONE' AND seen = 'PRESENT'
                    FROM agent_action WHERE idempotency_key = 'issue:978071'"""),
            new StoredTransition("the step of an ended removal is announced once", """
                    INSERT INTO agent_action(id,kind,lane_key,idempotency_key,delivery_key,state,attempts,max_attempts,
                            stop_reason,ended_at,created_at,updated_at,next_attempt_at,wanted,seen)
                        VALUES(gen_random_uuid(),'FILE_ISSUE','file_issue:978072:978072','issue:978072','v0:issue:978072',
                            'FAILED',5,5,'ATTEMPTS_EXHAUSTED',now(),now(),now(),now(),'GONE','UNKNOWN')""", """
                    UPDATE agent_action SET announced_at = now() WHERE idempotency_key = 'issue:978072'""", """
                    SELECT announced_at IS NOT NULL
                    FROM agent_action WHERE idempotency_key = 'issue:978072'"""),
            new StoredTransition(
                    "a review thread stays with its replies when its root comment is deleted",
                    """
                    INSERT INTO identity_provider(id,type,server_url) VALUES(997126,'GITHUB','https://github-997126.test');
                    INSERT INTO repository(id,native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                            html_url,pushed_at,visibility)
                        VALUES(997126,997126,997126,'repo','repo/w997126',false,false,false,'h',now(),'PUBLIC');
                    INSERT INTO issue(id,issue_type,native_id,provider_id,repository_id,number,created_at,state,
                            comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits)
                        VALUES(997126,'PULL_REQUEST',997126,997126,997126,1,now(),'OPEN',0,false,false,'Work',false,0,0,0,0);
                    INSERT INTO pull_request_review_thread(id,native_id,provider_id,pull_request_id,state)
                        VALUES(997126,997126,997126,997126,'UNRESOLVED');
                    INSERT INTO pull_request_review_comment(id,native_id,provider_id,pull_request_id,thread_id,line,
                            original_line,in_reply_to_id)
                        VALUES(997126,997126,997126,997126,997126,1,1,NULL),(997127,997127,997126,997126,997126,1,1,997126);
                    UPDATE pull_request_review_thread SET root_comment_id = 997126 WHERE id = 997126""",
                    "DELETE FROM pull_request_review_comment WHERE id = 997126",
                    """
                    SELECT t.root_comment_id IS NULL AND c.id = 997127 AND c.in_reply_to_id IS NULL
                    FROM pull_request_review_thread t JOIN pull_request_review_comment c ON c.thread_id = t.id
                    WHERE t.id = 997126"""),
            new StoredTransition(
                    "a GitLab review loses its author when its native id becomes the erased one (#6209)",
                    """
                    INSERT INTO identity_provider(id,type,server_url)
                        VALUES(997125,'GITLAB','https://gitlab-997125.test');
                    INSERT INTO "user"(id,native_id,provider_id,login,avatar_url,html_url,type)
                        VALUES(997125,997125,997125,'reviewer','a','h','USER');
                    INSERT INTO pull_request_review(id,native_id,provider_id,author_id,state,is_dismissed)
                        VALUES(997125,1997125,997125,997125,'COMMENTED',false)""",
                    "UPDATE pull_request_review SET author_id = NULL, native_id = -id WHERE id = 997125",
                    "SELECT author_id IS NULL AND native_id = -997125 FROM pull_request_review WHERE id = 997125"));

    /** A stopped erasure with this selection, then a ready export, published under its owner's fence as the worker does. */
    private static String stoppedErasure(String selections) {
        return """
            INSERT INTO person_data_request(id,completed_json,counts_json,created_at,expires_at,state,version,scope_json,
                    selections_json)
                VALUES('00000000-0000-0000-0000-000000978091','{}','{}',now(),now() + interval '1 day','FAILED',0,
                    '{"identities":[]}','%s');
            WITH fence AS MATERIALIZED (
                SELECT pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('978003') & 63) AS taken)
            INSERT INTO account_export(account_id,status,expires_at,payload)
                SELECT 978003,'READY',now() + interval '1 day','\\x01' FROM fence""".formatted(selections);
    }

    @Test
    void shouldApplyEveryRegisteredTransitionOnTheMigratedSchema() {
        var database = PostgreSQLTestContainer.createMigratedDatabase("stored_transitions");
        NativePracticeFixture.seedFeedbackParent(database);
        assertThat(refusals(database, TRANSITIONS)).isEmpty();
    }

    @Test
    void shouldReportARegisteredTransitionThatAConstraintRefuses() {
        var database = PostgreSQLTestContainer.createDatabase("stored_transitions_fixture");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE stored_state (id int PRIMARY KEY, state varchar(10) NOT NULL
                    CONSTRAINT ck_stored_state_state CHECK (state IN ('OPEN', 'CLOSED')))
                """);
        var close = new StoredTransition(
                "stored_state OPEN -> CLOSED",
                "INSERT INTO stored_state VALUES (1, 'OPEN')",
                "UPDATE stored_state SET state = 'CLOSED' WHERE id = 1",
                "SELECT state = 'CLOSED' FROM stored_state WHERE id = 1");
        var archive = new StoredTransition(
                "stored_state CLOSED -> ARCHIVED",
                "INSERT INTO stored_state VALUES (1, 'CLOSED')",
                "UPDATE stored_state SET state = 'ARCHIVED' WHERE id = 1",
                "SELECT state = 'ARCHIVED' FROM stored_state WHERE id = 1");

        assertThat(refusals(database, List.of(close, archive)))
                .singleElement()
                .asString()
                .startsWith("stored_state CLOSED -> ARCHIVED: ")
                .contains("ck_stored_state_state");
    }

    @Test
    void shouldReportARegisteredTransitionThatChangesNoRowOrMissesItsTargetState() {
        var database = PostgreSQLTestContainer.createDatabase("stored_transitions_unchanged");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE stored_state (id int PRIMARY KEY, state varchar(10) NOT NULL)
                """);
        var otherRow = new StoredTransition(
                "stored_state OPEN -> CLOSED on another row",
                "INSERT INTO stored_state VALUES (1, 'OPEN')",
                "UPDATE stored_state SET state = 'CLOSED' WHERE id = 2",
                "SELECT state = 'CLOSED' FROM stored_state WHERE id = 1");
        var wrongTarget = new StoredTransition(
                "stored_state OPEN -> CLOSED that writes OPEN",
                "INSERT INTO stored_state VALUES (1, 'OPEN')",
                "UPDATE stored_state SET state = 'OPEN' WHERE id = 1",
                "SELECT state = 'CLOSED' FROM stored_state WHERE id = 1");

        assertThat(refusals(database, List.of(otherRow, wrongTarget)))
                .containsExactly(
                        "stored_state OPEN -> CLOSED on another row: changed no row",
                        "stored_state OPEN -> CLOSED that writes OPEN: the arranged row did not reach the target state");
    }

    /**
     * Runs each transition in its own transaction, which it then rolls back. Deferred constraints are checked at once,
     * so a refusal that would come at commit is reported too.
     */
    private static List<String> refusals(TestDatabase database, List<StoredTransition> transitions) {
        var refusals = new ArrayList<String>();
        for (var transition : transitions) {
            try (var connection =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.execute("SET CONSTRAINTS ALL IMMEDIATE");
                statement.execute(transition.arrange());
                try {
                    if (statement.executeUpdate(transition.transition()) == 0)
                        refusals.add(transition.name() + ": changed no row");
                    else if (!reached(statement, transition))
                        refusals.add(transition.name() + ": the arranged row did not reach the target state");
                } catch (SQLException refused) {
                    refusals.add(transition.name() + ": " + refused.getMessage());
                } finally {
                    connection.rollback();
                }
            } catch (SQLException arrangement) {
                throw new IllegalStateException("Cannot arrange " + transition.name(), arrangement);
            }
        }
        return refusals;
    }

    private static boolean reached(Statement statement, StoredTransition transition) throws SQLException {
        try (var result = statement.executeQuery(transition.reached())) {
            return result.next() && result.getBoolean(1) && !result.next();
        }
    }

    /**
     * One state change of a stored row.
     *
     * @param arrange SQL that inserts the row, and any row it needs, in the source state
     * @param transition the write that the server runs to reach the target state
     * @param reached a query of one boolean row: whether the arranged row is in the target state
     */
    record StoredTransition(String name, String arrange, String transition, String reached) {}
}
