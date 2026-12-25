-- The open commands ended, and every other command keeps its state, its reason and the time that it settled.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (operation_id, command, state, reason, settled) AS (
            VALUES ('00000000-0000-0000-0000-000000979801'::uuid, 'WITHDRAW', 'ENDED', NULL, 'after'),
                   ('00000000-0000-0000-0000-000000979802'::uuid, 'POST_EXACT', 'ENDED', NULL, 'after'),
                   ('00000000-0000-0000-0000-000000979803'::uuid, 'WITHDRAW', 'DONE', NULL, 'kept'),
                   ('00000000-0000-0000-0000-000000979804'::uuid, 'POST_EXACT', 'REFUSED', 'DEADLINE', 'kept')),
        actual AS (
            SELECT operation_id, command::text, state::text, reason::text,
                   CASE WHEN state IN ('DONE', 'REFUSED') AND settled_at = '2026-10-02T00:00:00Z' THEN 'kept'
                        WHEN state = 'ENDED' AND settled_at > confirmed_at THEN 'after' END
            FROM card_command WHERE workspace_id = 979800)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded command on a feedback card does not have its expected state';
    END IF;
END
$$;
