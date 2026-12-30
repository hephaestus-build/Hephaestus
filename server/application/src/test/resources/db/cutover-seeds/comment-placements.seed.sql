-- The old release can have comments without any remaining send.
INSERT INTO workspace (id,slug,display_name,account_login,account_type,status)
VALUES (984100,'comments-984100','Comments','comments-984100','ORG','ACTIVE');
INSERT INTO account (id,display_name) VALUES (984100,'Earlier feedback developer');
INSERT INTO membership (workspace_id,account_id,role) VALUES (984100,984100,'MEMBER');
INSERT INTO practice (id,workspace_id,slug,kind,current_version_id)
VALUES (984100,984100,'explain-why','scm.pull_request',984100);
INSERT INTO practice_version (id,workspace_id,practice_id,number,definition)
VALUES (984100,984100,984100,1,(SELECT CASE
        WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1798604671463-8') THEN (d #- '{reads,contract}') - 'scan'
        WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1798502432000-1') THEN d #- '{reads,contract}'
        ELSE d END FROM (VALUES ('{
    "name":"Explain why", "criteria":"Explain the purpose of the change.", "about":"AUTHOR",
    "reviewOn":{"state":{"state":["OPEN"]},"events":["scm.pull_request.opened"]},
    "reads":{"sources":[{"need":"REQUIRED","source":"scm.pull-request.core"}],"contract":"1.3.0"},
    "reviewedBy":{"by":"HEPHAESTUS","limits":[],"humanReason":null},
    "guidance":{"guide":null,"visual":null,"goingWell":null,"whyItMatters":null,"whatGoodLooksLike":null},
    "script":null, "scan":null, "lineNotes":false, "appliesWhen":null
}'::jsonb)) AS practice(d)));
-- The review and the result need no input from a provider.
SET session_replication_role = replica;
INSERT INTO item (id, workspace_id, kind, source_id)
SELECT 984100+n, 984100, 'test.item', 984100+n FROM generate_series(1,6) n;
INSERT INTO review
SELECT written.* FROM jsonb_populate_record(NULL::review, jsonb_build_object(
    'id', '00000000-0000-0000-0000-000000984190', 'workspace_id', 984100, 'item_id', 984101, 'item_kind', 'test.item',
    'kind', 'ITEM', 'origin', 'EVENT', 'status', 'COMPLETE', 'ordered_at', now(), 'created_at', now(), 'completed_at', now(),
    'rollout_revision', 0, 'checks', '{}'::jsonb, 'cancel_requested', false,
    'version_kind', 'ITEM_REVISION', 'audience', 'PERSONAL')) written;
INSERT INTO result
SELECT written.* FROM jsonb_populate_record(NULL::result, jsonb_build_object(
    'id', '00000000-0000-0000-0000-000000984181', 'workspace_id', 984100,
    'review_id', '00000000-0000-0000-0000-000000984190', 'practice_id', 984100, 'item_id', 984101,
    'item_kind', 'test.item', 'person_account_id', 984100, 'about_account_id', 984100, 'about_role', 'AUTHOR', 'outcome', 'MET', 'evidence_version', 0,
    'recorded_at', now())) written;
DO $$
DECLARE
    has_kind boolean := EXISTS (SELECT FROM information_schema.columns
        WHERE table_schema='public' AND table_name='feedback' AND column_name='item_kind');
    has_audience boolean := EXISTS (SELECT FROM information_schema.columns
        WHERE table_schema='public' AND table_name='feedback' AND column_name='audience');
BEGIN
EXECUTE format($seed$
INSERT INTO feedback (id,workspace_id,review_id,item_id,person_account_id,destination,state,delivered_at%s)
SELECT ('00000000-0000-0000-0000-00000098410'||n)::uuid,984100,'00000000-0000-0000-0000-000000984190',
       984100+n,984100,'ON_WORK','DELIVERED',now()%s FROM generate_series(1,6) n;
$seed$, CASE WHEN has_kind THEN ',item_kind' ELSE '' END
        || CASE WHEN has_audience THEN ',audience,reviewed_item_id' ELSE '' END,
        CASE WHEN has_kind THEN ',''test.item''' ELSE '' END
        || CASE WHEN has_audience THEN ',''OPEN'',984101' ELSE '' END);
END $$;
INSERT INTO result_mark(id,workspace_id,result_id,kind,reason)
VALUES ('00000000-0000-0000-0000-000000984182',984100,'00000000-0000-0000-0000-000000984181','INCORRECT','Incorrect');
INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,note,decided_at)
VALUES ('00000000-0000-0000-0000-000000984183',984100,'00000000-0000-0000-0000-000000984104','WITHDRAW','Withdraw',now());
RESET session_replication_role;
-- With the triggers on, so that a release that stores facts of the result with its source sets them.
DO $$
BEGIN
    EXECUTE format('INSERT INTO %I (id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
        VALUES (''00000000-0000-0000-0000-000000984180'',984100,''00000000-0000-0000-0000-000000984102'',
                ''00000000-0000-0000-0000-000000984181'',984100,0)',
        CASE WHEN to_regclass('public.text_source') IS NULL THEN 'feedback_basis' ELSE 'text_source' END);
END $$;
DO $$
BEGIN
 IF to_regclass('comment_placement') IS NULL THEN
INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,state,stop_reason,write_started_at,
                           posted_at,external_ref,write_key)
SELECT ('00000000-0000-0000-0000-00000098411'||n)::uuid,984100,('00000000-0000-0000-0000-00000098410'||n)::uuid,
       'SUMMARY',0,CASE WHEN n IN (2,3) THEN 'RETRACTED' ELSE 'POSTED' END,
       CASE WHEN n=2 THEN 'RESULT_MARKED_INCORRECT' WHEN n=3 THEN 'REACTED_DISAGREE' WHEN n=5 THEN 'ITEM_NOT_VISIBLE' END,
       now(),now(),'provider:'||n,'key:'||n FROM generate_series(1,6) n;
 ELSE
    INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,stop_reason)
    SELECT ('00000000-0000-0000-0000-00000098411'||n)::uuid,984100,('00000000-0000-0000-0000-00000098410'||n)::uuid,
       'SUMMARY',0,
       CASE WHEN n=2 THEN 'RESULT_MARKED_INCORRECT' WHEN n=3 THEN 'REACTED_DISAGREE' WHEN n=5 THEN 'ITEM_NOT_VISIBLE' END FROM generate_series(1,6) n;
    INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,stop_reason,write_started_at,
                           posted_at,external_ref,write_key)
    SELECT ('00000000-0000-0000-0000-00000098411'||n)::uuid,984100,('00000000-0000-0000-0000-00000098410'||n)::uuid,
       CASE WHEN n IN (2,3,4) THEN 'GONE' ELSE 'PRESENT' END,
       CASE WHEN n IN (2,3) THEN 'GONE' WHEN n=5 THEN 'UNKNOWN' ELSE 'PRESENT' END,
       CASE WHEN n IN (2,3) THEN 'RETRACTED' ELSE 'POSTED' END,
       NULL,
       now(),now(),'provider:'||n,'key:'||n FROM generate_series(1,6) n;
 END IF;
    INSERT INTO agent_action
    SELECT action.* FROM jsonb_populate_record(NULL::agent_action,jsonb_build_object(
      'id',gen_random_uuid(),'workspace_id',984100,'state','ADMITTED','operation','RETRACT',
      'kind',CASE WHEN EXISTS (SELECT FROM pg_attribute WHERE attrelid='agent_action'::regclass
                                AND attname='operation' AND NOT attisdropped)
                  THEN 'WORK_COMMENT' ELSE 'RETRACT_FEEDBACK' END,
      'lane_key','feedback:00000000-0000-0000-0000-000000984106',
      'idempotency_key','feedback:00000000-0000-0000-0000-000000984106:1:RETRACT','delivery_key','v0:test:984106',
      'payload','{"feedbackId":"00000000-0000-0000-0000-000000984106","onlyMarked":true}'::jsonb,
      'attempts',0,'max_attempts',3,'checks',0,'lease_epoch',0,'next_attempt_at',now()+interval '1 year',
      'created_at',now(),'updated_at',now(),'wanted','PRESENT','wanted_revision',1,'seen','NOTHING')) action;
END $$;

-- Idle, resolved, actor erased, reopening, human takeover, a withdrawn GitLab resolve,
-- an unstarted resolve and a confirmed reopen. The last three share the sixth comment fixture.
DO $$
DECLARE
    t record;
    supports_reopen boolean := EXISTS (
        SELECT FROM information_schema.columns
        WHERE table_schema='public' AND table_name='thread_message' AND column_name='reopens');
BEGIN
 FOR t IN SELECT * FROM (VALUES
    (1,false,'DONE',NULL,NULL,'GITHUB',true,false),
    (2,true,'DONE',NULL,'42','GITHUB',true,true),
    (3,true,'DONE',NULL,NULL,'GITHUB',true,true),
    (4,false,'PENDING',NULL,NULL,'GITHUB',true,true),
    (5,true,'STOPPED','HUMAN_CONTROLLED','53','GITHUB',true,true),
    (6,true,'STOPPED','WITHDRAWN','64','GITLAB',false,true),
    (7,true,'PENDING',NULL,NULL,NULL,NULL,false),
    (8,false,'DONE',NULL,'75','GITHUB',true,false)
 ) AS old(n,resolved,state,reason,actor,provider,reopens,written)
 LOOP
    IF to_regclass('public.thread_message') IS NULL THEN
        INSERT INTO feedback_thread_resolution(id,workspace_id,item_id,thread_ref,copy_id,changed_at,
            generation,resolved,state,stop_reason,actor,provider,reopens,resolve_written)
        VALUES (('00000000-0000-0000-0000-00000098412'||t.n)::uuid,984100,984100+least(t.n,6),'thread-'||t.n,
            ('00000000-0000-0000-0000-00000098411'||least(t.n,6))::uuid,now(),t.n,t.resolved,t.state,t.reason,
            t.actor,t.provider,t.reopens,t.written);
    ELSE
        INSERT INTO feedback_thread_resolution(id,workspace_id,item_id,thread_ref,copy_id,changed_at,stop_reason)
        VALUES (('00000000-0000-0000-0000-00000098412'||t.n)::uuid,984100,984100+least(t.n,6),'thread-'||t.n,
            ('00000000-0000-0000-0000-00000098411'||least(t.n,6))::uuid,now(),
            CASE WHEN t.n=4 AND NOT supports_reopen THEN 'WITHDRAWN' ELSE t.reason END);
        INSERT INTO thread_message
        SELECT receipt.* FROM jsonb_populate_record(NULL::thread_message, jsonb_build_object(
            'id','00000000-0000-0000-0000-00000098412'||t.n,'workspace_id',984100,'generation',t.n,
            'wanted',CASE WHEN t.n<>1 AND (t.n<>4 OR supports_reopen) THEN t.resolved END,
            'seen',CASE WHEN t.n IN (2,3,8) THEN t.resolved END,
            'actor',t.actor,'provider',t.provider,'reopens',t.reopens,'resolve_written',t.written)) receipt;
    END IF;
 END LOOP;
END $$;
