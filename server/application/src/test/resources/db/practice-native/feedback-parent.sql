BEGIN;
SET LOCAL hephaestus.organization_id = '978000';
INSERT INTO account(id,display_name,status) VALUES(978007,'Other developer','ACTIVE');
INSERT INTO membership(workspace_id,account_id,role) VALUES(978001,978007,'MEMBER');
INSERT INTO review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,facts,recorded_at)
VALUES('00000000-0000-0000-0000-000000978021',978001,'00000000-0000-0000-0000-000000978011',978004,978005,978006,'github.pull_request',
 'native-v1',978003,'AUTHOR','MET','The change explains its purpose.',
 '{"source":"host","complete":true,"reads":1,"truncatedReads":0,"failedReads":0,"receipts":[]}',now());
INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
VALUES('00000000-0000-0000-0000-000000978041',978001,'00000000-0000-0000-0000-000000978011',978006,'github.pull_request',978003,
 'ON_WORK','DELIVERED','Explain the purpose.',now(),now()),
 ('00000000-0000-0000-0000-000000978044',978001,'00000000-0000-0000-0000-000000978011',978006,'github.pull_request',978003,
 'CONVERSATION','READY','Prepared brief.',now(),NULL);
INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)
VALUES('00000000-0000-0000-0000-000000978043',978001,'00000000-0000-0000-0000-000000978041','00000000-0000-0000-0000-000000978021',978003,0),
 ('00000000-0000-0000-0000-000000978046',978001,'00000000-0000-0000-0000-000000978044','00000000-0000-0000-0000-000000978021',978003,0);
COMMIT;
