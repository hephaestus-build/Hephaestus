-- Person-data requests of the previous release that name the two stores of support shares, and a finished data export of
-- a person whom the selection of an unfinished erasure reaches. A release without support shares names no such store.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (986201, 'support-share-erasures', 'Support shares', 'support-share-erasures', 'ORG', 'ACTIVE');
INSERT INTO account (id, display_name) VALUES (986202, 'Support shares');
INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
VALUES ('00000000-0000-0000-0000-000000986203', now(), now(), 986202, 986201);

WITH inventory AS (
    SELECT CASE WHEN to_regclass('public.support_share') IS NULL THEN '{}'
            ELSE '{"support_share":{"rows":[]},"support_share_received":{"rows":[]}}' END::jsonb AS selections,
        CASE WHEN to_regclass('public.support_share') IS NULL THEN '{}'
            ELSE '{"support_share":1,"support_share_received":2}' END::jsonb AS counts,
        CASE WHEN to_regclass('public.support_share') IS NULL THEN '{}'
            ELSE '{"support_share":{"count":1,"completedAt":"2026-12-01T00:00:00Z"}}' END::jsonb AS completed,
        '{"conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":986201}}]}}'::jsonb AS other
)
INSERT INTO person_data_request (id, state, created_at, expires_at, delivered_at, next_check_at, version,
    selections_json, counts_json, completed_json)
SELECT '00000000-0000-0000-0000-000000986211'::uuid, 'PREVIEW', now(), now() + interval '1 day', now(), NULL, 0,
    (selections || other)::text, (counts || '{"result_mark":3}')::text, '{}' FROM inventory
UNION ALL
-- Only the finished stores still name a support share. The next check is far away, so that no server continues this
-- erasure during the test. Its selection reaches nobody: a new erasure ends each finished export that it reaches.
SELECT '00000000-0000-0000-0000-000000986212', 'ERASING', now(), now() + interval '1 day', NULL,
    now() + interval '1 year', 0, '{"result_mark":{"rows":[]}}', '{"result_mark":3}',
    (completed || '{"result_mark":{"count":3,"completedAt":"2026-12-01T00:00:00Z"}}')::text FROM inventory
UNION ALL
-- This selection reaches the owner of the export, so its change would end the export if the trigger fired.
SELECT '00000000-0000-0000-0000-000000986213', 'FAILED', now(), now() + interval '1 day', NULL, NULL, 0,
    (selections || other)::text, (counts || '{"result_mark":3}')::text, completed::text FROM inventory
UNION ALL
-- A failed erasure can have no selection, and its counts still name both stores.
SELECT '00000000-0000-0000-0000-000000986215', 'FAILED', now(), now() + interval '1 day', NULL, NULL, 0, NULL,
    (counts || '{"result_mark":3}')::text, '{}' FROM inventory
UNION ALL
-- The words of a receipt stay as they are, also the names of the two stores.
SELECT '00000000-0000-0000-0000-000000986214', 'COMPLETE', now(), now() + interval '1 day', NULL, NULL, 0, NULL,
    '{"support_share":1,"result_mark":3}', '{"support_share":{"count":1,"completedAt":"2026-12-01T00:00:00Z"}}'
FROM inventory;

DO $$
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('986202') & 63);
    INSERT INTO account_export (id, account_id, status, payload, completed_at, expires_at)
    VALUES (986204, 986202, 'READY', 'the export'::bytea, now(), now() + interval '48 hours');
END
$$;
