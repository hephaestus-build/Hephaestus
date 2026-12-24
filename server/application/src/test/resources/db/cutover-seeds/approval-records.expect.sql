-- The unsent feedback that was rejected last is rejected by its own state, and all other feedback keeps its state. Exactly
-- the approved feedback has a mark in its checks. Only the withdrawal and the restoration remain, unchanged.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, state, stop_reason, approved_at) AS (
            VALUES ('00000000-0000-0000-0000-000000979601'::uuid, 'REJECTED', NULL, NULL),
                   ('00000000-0000-0000-0000-000000979602'::uuid, 'REJECTED', NULL, '2026-10-03T00:21:59Z'),
                   ('00000000-0000-0000-0000-000000979603'::uuid, 'WITHHELD', 'RESULT_MARKED_INCORRECT', '2026-10-03T00:25:00.000000Z'),
                   ('00000000-0000-0000-0000-000000979604'::uuid, 'REJECTED', NULL, NULL),
                   ('00000000-0000-0000-0000-000000979605'::uuid, 'DELIVERED', NULL, '2026-10-03T00:27:00.000000Z'),
                   ('00000000-0000-0000-0000-000000979606'::uuid, 'WITHHELD', 'RESULT_MARKED_INCORRECT', NULL)),
        actual AS (SELECT id, state::text, stop_reason::text, checks #>> '{APPROVED,evaluatedAt}'
                   FROM feedback WHERE workspace_id = 979600)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded piece of feedback does not have its expected state or mark';
    END IF;
    IF EXISTS (
        WITH expected (id, action, note, content_digest) AS (
            VALUES ('00000000-0000-0000-0000-000000979628'::uuid, 'WITHDRAW', 'WITHDRAW note', repeat('b', 64)),
                   ('00000000-0000-0000-0000-000000979629'::uuid, 'RESTORE', 'RESTORE note', NULL)),
        actual AS (SELECT id, action::text, note, content_digest::text FROM feedback_decision
                   WHERE workspace_id = 979600)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded decisions are not exactly the withdrawal and the restoration';
    END IF;
END
$$;
