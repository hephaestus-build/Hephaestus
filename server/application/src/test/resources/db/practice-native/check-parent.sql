BEGIN;
INSERT INTO account(id,display_name,status) VALUES(978003,'Developer','ACTIVE');
INSERT INTO membership(workspace_id,account_id,role) VALUES(978001,978003,'MEMBER');
INSERT INTO learning_entry(id,workspace_id,type,key) VALUES(978004,978001,'PRACTICE','native-practice');
INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,type,source,number,name,summary,page,published_at)
VALUES(978005,978001,978004,'PRACTICE','PAGE',1,'Native practice','Explain the purpose.','Explain the purpose.',now());
UPDATE learning_entry SET state='ACTIVE', current_version_id=978005 WHERE id=978004;
INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,version_kind,audience)
VALUES('00000000-0000-0000-0000-000000978011',978001,978006,'github.pull_request','ITEM','native-v1','REQUEST','QUEUED',now(),
       'ITEM_REVISION','PERSONAL');
INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status)
VALUES('00000000-0000-0000-0000-000000978011',978001,978004,978005,'READY');
INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version)
VALUES('00000000-0000-0000-0000-000000978011',978001,978004,978006,'github.pull_request','native-v1');
COMMIT;
