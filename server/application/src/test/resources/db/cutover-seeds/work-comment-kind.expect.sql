-- Each seeded comment is still there once, in its state, with one kind. Its operation says what the earlier kind said,
-- and a readback is no post.
DO $$
BEGIN
    IF EXISTS (
        WITH expected AS (
            SELECT 'work-comment-kind:' || stored.name || ':' || message.operation, 'WORK_COMMENT', message.operation,
                   split_part(stored.name, ':', 1)
            FROM (VALUES ('POST'), ('READBACK'), ('EDIT'), ('RETRACT')) AS message (operation)
            CROSS JOIN (VALUES ('ADMITTED'), ('EXECUTING'), ('EXECUTING:started'), ('DONE:started'),
                               ('UNCERTAIN:started'), ('FAILED'), ('CANCELLED')) AS stored (name)
            WHERE message.operation NOT IN ('EDIT', 'READBACK')
               OR split_part(stored.name, ':', 1) NOT IN ('ADMITTED', 'EXECUTING')),
        actual AS (
            SELECT idempotency_key::text, kind::text, operation::text, state::text
            FROM agent_action WHERE workspace_id = 983110)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A comment on the work does not have its expected kind, operation or state';
    END IF;
END
$$;
