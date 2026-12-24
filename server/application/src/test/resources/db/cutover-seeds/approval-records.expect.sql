-- The unsent feedback that was rejected last is rejected by its own state, all other feedback keeps its state, and only
-- the withdrawal and the restoration remain, unchanged.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, state, stop_reason) AS (
            VALUES ('00000000-0000-0000-0000-000000979601'::uuid, 'REJECTED', NULL),
                   ('00000000-0000-0000-0000-000000979602'::uuid, 'REJECTED', NULL),
                   ('00000000-0000-0000-0000-000000979603'::uuid, 'WITHHELD', 'RESULT_MARKED_INCORRECT'),
                   ('00000000-0000-0000-0000-000000979604'::uuid, 'REJECTED', NULL),
                   ('00000000-0000-0000-0000-000000979605'::uuid, 'DELIVERED', NULL),
                   ('00000000-0000-0000-0000-000000979606'::uuid, 'WITHHELD', 'RESULT_MARKED_INCORRECT')),
        actual AS (SELECT id, state::text, stop_reason::text FROM feedback WHERE workspace_id = 979600)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded piece of feedback does not have its expected state';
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
