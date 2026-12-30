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
-- Three releases read this file. Each one stores the first of these forms that is complete for it.
INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
SELECT 978005,978001,978004,1,
    CASE WHEN public.practice_definition_complete(d) THEN d
         WHEN public.practice_definition_complete(d || '{"scan":null}') THEN d || '{"scan":null}'
         ELSE jsonb_set(d || '{"scan":null}', '{reads,contract}', '"3.0.0"') END
FROM (VALUES (
 '{"name":"Native practice","criteria":"Explain the purpose.","about":"AUTHOR",
   "reviewOn":{"events":["scm.pull_request.opened"],"state":{}},"appliesWhen":null,
   "reads":{"sources":[{"source":"scm.pull-request.core","need":"COMPLETE"}]},
   "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,
   "lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}'::jsonb)) AS practice_input(d);
INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,version_kind,audience)
VALUES('00000000-0000-0000-0000-000000978011',978001,978006,'scm.pull_request','ITEM','native-v1','REQUEST','QUEUED',now(),
       'ITEM_REVISION','PERSONAL');
-- A release without the column level ignores that key.
INSERT INTO review_practice
SELECT (jsonb_populate_record(NULL::review_practice,
  '{"review_id":"00000000-0000-0000-0000-000000978011","workspace_id":978001,"practice_id":978004,
    "practice_version_id":978005,"status":"READY","level":"ITEM"}')).*;
INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version)
VALUES('00000000-0000-0000-0000-000000978011',978001,978004,978006,'scm.pull_request','native-v1');
COMMIT;
