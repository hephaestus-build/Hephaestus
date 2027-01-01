BEGIN;
INSERT INTO organization(id, name, host) VALUES (978000, 'Native', 'native.example.test');
SET LOCAL hephaestus.organization_id = '978000';
INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
VALUES(978001,'native-results','Native results','native-results','ORG','ACTIVE'),
      (978002,'foreign-results','Foreign results','foreign-results','ORG','ACTIVE');
INSERT INTO account(id,display_name,status) VALUES(978003,'Developer','ACTIVE');
INSERT INTO membership(workspace_id,account_id,role) VALUES(978001,978003,'MEMBER');
INSERT INTO integration_server(id,type,server_url)
VALUES(978007,'GITHUB','https://github.com');
INSERT INTO item(id,workspace_id,kind,server_id,native_id,source_tool)
VALUES(978006,978001,'github.pull_request',978007,'42','GITHUB');
INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)
VALUES(978004,978001,'native-practice','change',978005,'AUTOMATIC');
INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
SELECT 978005,978001,978004,1,
    d
FROM (VALUES (
 '{"name":"Native practice","criteria":"Explain the purpose.","about":"AUTHOR",
   "reviewOn":{"events":["opened"],"state":{}},"appliesWhen":null,
   "reads":{"sources":[{"source":"scm.pull-request.core","need":"COMPLETE"}]},
   "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,
   "commentAtPlace":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}'::jsonb)) AS practice_input(d);
INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,version_kind,audience)
VALUES('00000000-0000-0000-0000-000000978011',978001,978006,'github.pull_request','ITEM','native-v1','REQUEST','QUEUED',now(),
       'ITEM_REVISION','PERSONAL');
INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status)
VALUES('00000000-0000-0000-0000-000000978011',978001,978004,978005,'READY');
INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version)
VALUES('00000000-0000-0000-0000-000000978011',978001,978004,978006,'github.pull_request','native-v1');
COMMIT;
