BEGIN;
INSERT INTO review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,facts,recorded_at)
VALUES('00000000-0000-0000-0000-000000978021',978001,'00000000-0000-0000-0000-000000978011',978004,978005,978006,'github.pull_request',
 'native-v1',978003,'AUTHOR','MET','The change explains its purpose.',
 '{"source":"host","complete":true,"reads":1,"truncatedReads":0,"failedReads":0,"receipts":[]}',now());
COMMIT;
