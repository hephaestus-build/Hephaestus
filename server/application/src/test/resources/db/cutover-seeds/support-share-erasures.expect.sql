-- An unfinished request keeps every store except the two of support shares. A receipt and a finished export stay.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, state, selections, counts, completed) AS (VALUES
            ('00000000-0000-0000-0000-000000979811'::uuid, 'PREVIEW',
                '{"conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":979801}}]}}'::jsonb,
                '{"result_mark":3}'::jsonb, '{}'::jsonb),
            ('00000000-0000-0000-0000-000000979812', 'ERASING', '{"result_mark":{"rows":[]}}',
                '{"result_mark":3}', '{"result_mark":{"count":3,"completedAt":"2026-12-01T00:00:00Z"}}'),
            ('00000000-0000-0000-0000-000000979813', 'FAILED',
                '{"conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":979801}}]}}',
                '{"result_mark":3}', '{}'),
            ('00000000-0000-0000-0000-000000979814', 'COMPLETE', NULL, '{"support_share":1,"result_mark":3}',
                '{"support_share":{"count":1,"completedAt":"2026-12-01T00:00:00Z"}}'),
            ('00000000-0000-0000-0000-000000979815', 'FAILED', NULL, '{"result_mark":3}', '{}')),
        actual AS (
            SELECT id, state, selections_json::jsonb, counts_json::jsonb, completed_json::jsonb FROM person_data_request
            WHERE id BETWEEN '00000000-0000-0000-0000-000000979811' AND '00000000-0000-0000-0000-000000979815')
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The upgrade did not remove exactly the support shares from the unfinished requests';
    END IF;
    IF NOT EXISTS (SELECT FROM person_data_request
                   WHERE id = '00000000-0000-0000-0000-000000979811' AND delivered_at IS NOT NULL) THEN
        RAISE EXCEPTION 'The preview lost the time of its delivery';
    END IF;
    IF NOT EXISTS (SELECT FROM account_export
                   WHERE id = 979804 AND status = 'READY' AND payload = 'the export'::bytea) THEN
        RAISE EXCEPTION 'The upgrade ended a finished data export';
    END IF;
END
$$;
