BEGIN;
INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
VALUES(978001,'native-results','Native results','native-results','ORG','ACTIVE'),
      (978002,'foreign-results','Foreign results','foreign-results','ORG','ACTIVE');
INSERT INTO account(id,display_name,status) VALUES(978003,'Developer','ACTIVE');
INSERT INTO membership(workspace_id,account_id,role) VALUES(978001,978003,'MEMBER');
INSERT INTO item(id,workspace_id,kind,source_id)
VALUES(978006,978001,'scm.pull_request',42);
INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)
VALUES(978004,978001,'native-practice','scm.pull_request',978005,'AUTOMATIC');
INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
VALUES(978005,978001,978004,1,
 '{"name":"Native practice","criteria":"Explain the purpose.","about":"AUTHOR",
   "reviewOn":{"events":["scm.pull_request.opened"],"state":{}},"appliesWhen":null,
   "reads":{"contract":"3.0.0","sources":[{"source":"scm.pull-request.core","need":"COMPLETE"}]},
   "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,"scan":null,
   "lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}'::jsonb - CASE WHEN to_regclass('public.uk_review_scan_active_workspace') IS NULL THEN 'scan' ELSE '' END);
INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,version_kind,audience)
VALUES('00000000-0000-0000-0000-000000978011',978001,978006,'scm.pull_request','ITEM','native-v1','REQUEST','QUEUED',now(),
       'ITEM_REVISION','PERSONAL');
INSERT INTO review_practice
SELECT * FROM jsonb_populate_record(NULL::review_practice, '{
    "review_id":"00000000-0000-0000-0000-000000978011","workspace_id":978001,"practice_id":978004,
    "practice_version_id":978005,"status":"READY","level":"ITEM"}');
INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version)
VALUES('00000000-0000-0000-0000-000000978011',978001,978004,978006,'scm.pull_request','native-v1');
COMMIT;
