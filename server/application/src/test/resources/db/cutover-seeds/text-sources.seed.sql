-- One result citation, an entry and two deliveries of the same document. The document need not still exist.
DO $$
DECLARE
    has_kind boolean;
    basis uuid := '00000000-0000-0000-0000-000000976860';
    source uuid := '00000000-0000-0000-0000-000000976852';
    turn_key uuid := '00000000-0000-0000-0000-000000976853';
BEGIN
INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
VALUES(976801,'source-records','Native results','source-records','ORG','ACTIVE'),
      (976802,'other-source-records','Foreign results','other-source-records','ORG','ACTIVE');
INSERT INTO account(id,display_name,status) VALUES(976803,'Developer','ACTIVE');
INSERT INTO membership(workspace_id,account_id,role) VALUES(976801,976803,'MEMBER');
INSERT INTO item(id,workspace_id,kind,source_id)
VALUES(976806,976801,'scm.pull_request',42);
INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)
VALUES(976804,976801,'native-practice','scm.pull_request',976805,'AUTOMATIC');
INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
VALUES(976805,976801,976804,1,
 '{"name":"Native practice","criteria":"Explain the purpose.","about":"AUTHOR",
   "reviewOn":{"events":["scm.pull_request.opened"],"state":{}},"appliesWhen":null,
   "reads":{"contract":"3.0.0","sources":[{"source":"scm.pull-request.core","need":"COMPLETE"}]},
   "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,"scan":null,
   "lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}'::jsonb - CASE WHEN to_regclass('public.uk_review_scan_active_workspace') IS NULL THEN 'scan' ELSE '' END);
has_kind := EXISTS (SELECT FROM information_schema.columns
                    WHERE table_schema='public' AND table_name='review' AND column_name='item_kind');
EXECUTE format($seed$
INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,version_kind,audience%s)
VALUES('00000000-0000-0000-0000-000000976811',976801,976806,'ITEM','native-v1','REQUEST','QUEUED',now(),
       'ITEM_REVISION','PERSONAL'%s)
$seed$, CASE WHEN has_kind THEN ', item_kind' ELSE '' END,
        CASE WHEN has_kind THEN ', ''scm.pull_request''' ELSE '' END);
INSERT INTO review_practice
SELECT * FROM jsonb_populate_record(NULL::review_practice, '{
    "review_id":"00000000-0000-0000-0000-000000976811","workspace_id":976801,"practice_id":976804,
    "practice_version_id":976805,"status":"READY","level":"ITEM"}');
has_kind := EXISTS (SELECT FROM information_schema.columns
                    WHERE table_schema='public' AND table_name='review_item' AND column_name='item_kind');
EXECUTE format($seed$
INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_version%s)
VALUES('00000000-0000-0000-0000-000000976811',976801,976804,976806,'native-v1'%s)
$seed$, CASE WHEN has_kind THEN ', item_kind' ELSE '' END,
        CASE WHEN has_kind THEN ', ''scm.pull_request''' ELSE '' END);
has_kind := EXISTS (SELECT FROM information_schema.columns
                    WHERE table_schema='public' AND table_name='result' AND column_name='item_kind');
EXECUTE format($seed$
INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_version,person_account_id,outcome,summary,%s,recorded_at%s)
VALUES('00000000-0000-0000-0000-000000976821',976801,'00000000-0000-0000-0000-000000976811',976804,976805,976806,
 'native-v1',976803,'MET','The change explains its purpose.',
 '{"source":"host","complete":true,"reads":1,"truncatedReads":0,"failedReads":0,"receipts":[]}',now()%s)
$seed$, CASE WHEN EXISTS (SELECT FROM information_schema.columns
                          WHERE table_schema='public' AND table_name='result' AND column_name='facts')
             THEN 'facts' ELSE 'coverage' END,
        CASE WHEN has_kind THEN ', item_kind' ELSE '' END,
        CASE WHEN has_kind THEN ', ''scm.pull_request''' ELSE '' END);
has_kind := EXISTS (SELECT FROM information_schema.columns
                    WHERE table_schema='public' AND table_name='feedback' AND column_name='item_kind');
EXECUTE format($seed$
INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,created_at,delivered_at%s)
VALUES('00000000-0000-0000-0000-000000976841',976801,'00000000-0000-0000-0000-000000976811',976806,976803,
 'ON_WORK','DELIVERED','Explain the purpose.',now(),now()%s)
$seed$, CASE WHEN has_kind THEN ', item_kind' ELSE '' END,
        CASE WHEN has_kind THEN ', ''scm.pull_request''' ELSE '' END);
INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)
VALUES('00000000-0000-0000-0000-000000976851',976801,976803,'2026-01-01T00:00:00Z','2026-01-01T00:00:00Z');
INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,leased_until,available_at,
 start_within_seconds,created_at,started_at)
VALUES('00000000-0000-0000-0000-000000976858',976801,'TURN','INTERACTIVE',
 'conversation:00000000-0000-0000-0000-000000976851','LEASED',0,1,now()+interval '5 minutes','2026-01-01T00:00:00Z',
 180,'2026-01-01T00:00:00Z','2026-01-01T00:00:00Z');
INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,attempt,run_id,started_at,created_at)
VALUES('00000000-0000-0000-0000-000000976853',976801,'00000000-0000-0000-0000-000000976851',976803,'native-turn',
 'RUNNING','APP',1,'00000000-0000-0000-0000-000000976858','2026-01-01T00:00:00Z','2026-01-01T00:00:00Z');
INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,turn_id,created_at)
VALUES('00000000-0000-0000-0000-000000976852',976801,'00000000-0000-0000-0000-000000976851',976803,1,'ANSWER','APP',
 'Actual shown words.',
 '{"type":"message","id":"native-answer","message":{"role":"assistant","content":[{"type":"text","text":"Actual shown words."}]}}',
 '00000000-0000-0000-0000-000000976853','2026-01-01T00:00:00Z');
INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,turn_id,basis_id,created_at)
VALUES('00000000-0000-0000-0000-000000976854',976801,'00000000-0000-0000-0000-000000976851',976803,2,'ANSWER','APP',
 'Read the first answer.',
 '{"type":"message","id":"second-answer","message":{"role":"assistant","content":[{"type":"text","text":"Read the first answer."}]}}',
 turn_key,basis,'2026-01-01T00:00:01Z');
IF to_regclass('public.text_source') IS NULL THEN
    INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
    VALUES ('00000000-0000-0000-0000-000000976843',976801,'00000000-0000-0000-0000-000000976841',
            '00000000-0000-0000-0000-000000976821',976803,2);
    INSERT INTO basis_edge(workspace_id,basis_id,source_kind,source_id,source_revision)
    VALUES (976801,basis,'ENTRY',source,3);
    INSERT INTO basis_source_edge(workspace_id,basis_id,turn_id,source_kind,source_id,via,file,source_revision)
    VALUES (976801,basis,turn_key,'OUTLINE_DOCUMENT',15,'ARCHIVE','plan.md',NULL),
           (976801,basis,turn_key,'OUTLINE_DOCUMENT',15,'FETCH','',NULL),
           (976801,basis,turn_key,'REPOSITORY',82,'LOAD','','abc123');
ELSE
    INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
    VALUES ('00000000-0000-0000-0000-000000976843',976801,'00000000-0000-0000-0000-000000976841',
            '00000000-0000-0000-0000-000000976821',976803,2);
    INSERT INTO text_source(workspace_id,basis_id,source_kind,entry_id,source_revision)
    VALUES (976801,basis,'ENTRY',source,'3');
    INSERT INTO text_source(workspace_id,basis_id,turn_id,source_kind,read_id,via,file,source_revision)
    VALUES (976801,basis,turn_key,'OUTLINE_DOCUMENT','15','ARCHIVE','plan.md',NULL),
           (976801,basis,turn_key,'OUTLINE_DOCUMENT','15','FETCH','',NULL),
           (976801,basis,turn_key,'REPOSITORY','82','LOAD','','abc123');
END IF;
END $$;
