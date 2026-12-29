BEGIN;
UPDATE review SET status='RUNNING' WHERE id='00000000-0000-0000-0000-000000978011';
INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,
                   version_kind,audience,completed_at)
VALUES ('00000000-0000-0000-0000-000000978062',978001,978006,'scm.pull_request','ITEM','native-v2','REQUEST',
        'RUNNING',now(),'ITEM_REVISION','PERSONAL',NULL),
       ('00000000-0000-0000-0000-000000978063',978001,978006,'scm.pull_request','ITEM','native-v3','REQUEST',
        'COMPLETE',now(),'ITEM_REVISION','PERSONAL',now()),
       ('00000000-0000-0000-0000-000000978064',978001,978006,'scm.pull_request','ITEM','native-v4','REQUEST',
        'COMPLETE',now(),'ITEM_REVISION','PERSONAL',now()),
       ('00000000-0000-0000-0000-000000978065',978001,978006,'scm.pull_request','ITEM','native-v5','REQUEST',
        'COMPLETE',now(),'ITEM_REVISION','PERSONAL',now());

INSERT INTO agent_run(id,workspace_id,kind,holder,band,concurrency_key,state,lease_epoch,leased_until,started_at)
VALUES ('00000000-0000-0000-0000-000000978066',978001,'REVIEW_COMPOSE','SANDBOX','BATCH','cutover-writing',
        'QUEUED',0,NULL,NULL),
       ('00000000-0000-0000-0000-000000978067',978001,'REVIEW_COMPOSE','SANDBOX','BATCH','cutover-empty',
        'LEASED',1,now()+interval '1 hour',now());
INSERT INTO agent_run(id,workspace_id,kind,holder,band,concurrency_key,state,lease_epoch,started_at,ended_at,stop_reason)
VALUES ('00000000-0000-0000-0000-000000978068',978001,'REVIEW_COMPOSE','SANDBOX','BATCH','cutover-finished',
        'ENDED',1,now()-interval '1 minute',now(),'COMPLETED'),
       ('00000000-0000-0000-0000-000000978069',978001,'REVIEW_COMPOSE','SANDBOX','BATCH','cutover-finished-empty',
        'ENDED',1,now()-interval '1 minute',now(),'COMPLETED');
INSERT INTO review_job(id,review_id,workspace_id,submitted_at,trace_id,input,config_snapshot,run_id,
                       status,started_at,admission_attempt,admission_digest)
VALUES ('00000000-0000-0000-0000-000000978071','00000000-0000-0000-0000-000000978011',978001,
        now(),repeat('f',32),'{}','{}','00000000-0000-0000-0000-000000978066','QUEUED',NULL,0,repeat('b',64)),
       ('00000000-0000-0000-0000-000000978072','00000000-0000-0000-0000-000000978062',978001,
        now(),repeat('e',32),'{}','{}','00000000-0000-0000-0000-000000978067','RUNNING',now(),0,repeat('a',64));
INSERT INTO review_job(id,review_id,workspace_id,submitted_at,trace_id,input,config_snapshot,run_id,
                       status,started_at,completed_at,processing_status,admission_attempt,admission_digest)
VALUES ('00000000-0000-0000-0000-000000978073','00000000-0000-0000-0000-000000978064',978001,
        now(),repeat('d',32),'{}','{}','00000000-0000-0000-0000-000000978068','COMPLETED',now(),now(),'PENDING',0,repeat('c',64)),
       ('00000000-0000-0000-0000-000000978074','00000000-0000-0000-0000-000000978065',978001,
        now(),repeat('c',32),'{}','{}','00000000-0000-0000-0000-000000978069','COMPLETED',now(),now(),'PENDING',0,repeat('d',64));
INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                            run_id,lease_epoch,started_at,occurred_at,call_state,model_kind)
VALUES ('00000000-0000-0000-0000-000000978075',978001,'REVIEW_JOB','REVIEW_JOB',
        '00000000-0000-0000-0000-000000978072',1,'00000000-0000-0000-0000-000000978062',
        '00000000-0000-0000-0000-000000978067',1,now(),now(),'OPEN','CHAT');
INSERT INTO composition_record(id,workspace_id,review_id,public_review_at)
VALUES ('00000000-0000-0000-0000-000000978078',978001,'00000000-0000-0000-0000-000000978063','2026-01-01T00:01:00Z');

INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,delivered_at,replaces_id)
VALUES ('00000000-0000-0000-0000-000000978081',978001,'00000000-0000-0000-0000-000000978011',978006,'scm.pull_request',978003,
        'PRACTICE_PAGE','READY','Unread card',NULL,NULL),
       ('00000000-0000-0000-0000-000000978082',978001,'00000000-0000-0000-0000-000000978011',978006,'scm.pull_request',978003,
        'ON_WORK','READY','Comment waiting for its send',NULL,NULL),
       ('00000000-0000-0000-0000-000000978083',978001,'00000000-0000-0000-0000-000000978011',978006,'scm.pull_request',978003,
        'CONVERSATION','REPLACED','Earlier link',NULL,NULL),
       ('00000000-0000-0000-0000-000000978084',978001,'00000000-0000-0000-0000-000000978011',978006,'scm.pull_request',978003,
        'CONVERSATION','DELIVERED','Delivered draft',now(),'00000000-0000-0000-0000-000000978083'),
       ('00000000-0000-0000-0000-000000978085',978001,'00000000-0000-0000-0000-000000978011',978006,'scm.pull_request',978003,
        'CONVERSATION','UNCONFIRMED','Interrupted write',NULL,NULL),
       ('00000000-0000-0000-0000-000000978086',978001,'00000000-0000-0000-0000-000000978064',978006,'scm.pull_request',978003,
        'PRACTICE_PAGE','READY','Card from ended composition',NULL,NULL),
       ('00000000-0000-0000-0000-000000978090',978001,'00000000-0000-0000-0000-000000978011',978006,'scm.pull_request',978003,
        'CONVERSATION','READY','Draft that nobody read',NULL,NULL);
INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_write_key,
                          chat_write_started_at,chat_posted_at,conversation_turn_id,conversation_entry_id)
VALUES ('00000000-0000-0000-0000-000000978087',978001,'00000000-0000-0000-0000-000000978084','CHAT_TURN',0,
        'POSTED','shown',now()-interval '1 minute',now(),'00000000-0000-0000-0000-000000978053',
        '00000000-0000-0000-0000-000000978052'),
       ('00000000-0000-0000-0000-000000978088',978001,'00000000-0000-0000-0000-000000978085','CHAT_TURN',0,
        'WRITE_STARTED','interrupted',now(),NULL,'00000000-0000-0000-0000-000000978053',NULL);
UPDATE conversation_entry SET payload =
    '{"type":"message","id":"native-answer","message":{"role":"assistant","content":[
      {"type":"toolCall","id":"show-1","name":"show_feedback","arguments":{
        "feedbackId":"00000000-0000-0000-0000-000000978084","text":"Actual shown words."}}]}}'
WHERE id='00000000-0000-0000-0000-000000978052';
INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,turn_id,created_at)
VALUES ('00000000-0000-0000-0000-000000978054',978001,'00000000-0000-0000-0000-000000978051',978003,2,
        'TOOL_RESULT','APP','','{"type":"message","id":"show-1-ok","message":{"role":"toolResult","toolName":"show_feedback","toolCallId":"show-1","isError":false}}',
        '00000000-0000-0000-0000-000000978053',now());
UPDATE conversation_turn SET status='DONE',finished_at=now() WHERE id='00000000-0000-0000-0000-000000978053';
UPDATE agent_run SET state='ENDED',leased_until=NULL,ended_at=now(),stop_reason='COMPLETED'
WHERE id='00000000-0000-0000-0000-000000978058';
INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
VALUES ('00000000-0000-0000-0000-000000978092',978001,'00000000-0000-0000-0000-000000978084',
        '00000000-0000-0000-0000-000000978021',978003,0);
INSERT INTO result_mark(id,workspace_id,result_id,kind,reason,created_by_id,created_at)
VALUES ('00000000-0000-0000-0000-000000978089',978001,'00000000-0000-0000-0000-000000978021','INCORRECT',
        'The result used the wrong lines.',978003,now());

INSERT INTO person_data_request(id,state,created_at,expires_at,version,scope_json,selections_json,counts_json,completed_json)
SELECT id::uuid,state,now(),now()+interval '1 day',0,'{"accountId":978003,"identities":[]}',
    '{"review_step":{"rows":[]},"review_composition_basis":{"rows":[]},"composer_transcript_part":{"rows":[]},
      "feedback":{"rows":[{"columns":{"id":"00000000-0000-0000-0000-000000978041","workspace_id":"978001"}}]}}',
    '{"review_step":0,"review_composition_basis":0,"composer_transcript_part":0,"feedback":1}',
    '{"review_step":{"count":0},"review_composition_basis":{"count":0},"composer_transcript_part":{"count":0}}'
FROM (VALUES ('00000000-0000-0000-0000-000000978094','PREVIEW'),
             ('00000000-0000-0000-0000-000000978095','ERASING'),
             ('00000000-0000-0000-0000-000000978096','FAILED'),
             ('00000000-0000-0000-0000-000000978097','COMPLETE')) r(id,state);
WITH fence AS MATERIALIZED (
    SELECT pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('978003') & 63)
)
INSERT INTO account_export(account_id,status,completed_at,expires_at,payload)
SELECT 978003,'READY',now(),now()+interval '1 day','\x01' FROM fence;

CREATE SCHEMA IF NOT EXISTS diagnosis AUTHORIZATION hephaestus_owner;
CREATE FUNCTION diagnosis.review_composition_times() RETURNS bigint LANGUAGE sql AS
    'SELECT count(*) FROM public.composition_record';
CREATE FUNCTION diagnosis.review_composition_basis_sizes() RETURNS bigint LANGUAGE sql AS
    'SELECT count(*) FROM public.review_composition_basis';
ALTER FUNCTION diagnosis.review_composition_times() OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_composition_basis_sizes() OWNER TO hephaestus_owner;
COMMIT;
