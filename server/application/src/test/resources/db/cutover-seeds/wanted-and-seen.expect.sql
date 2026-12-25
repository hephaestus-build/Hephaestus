-- Each seeded action is still there once, in its state. A confirmed one was seen as it is wanted, and one whose write
-- may have reached the provider is unknown, so a server reads or looks before it writes. Only a removal wants its
-- effect gone, and every action is at its first revision. SLACK_REPLY_DELETE is gone: each erasure that waits asks for
-- the removal of its replies again, on the action of the reply.
DO $$
BEGIN
    IF EXISTS (
        WITH message (name, wanted) AS (
            VALUES ('wanted-and-seen:EMAIL', 'PRESENT'), ('wanted-and-seen:FILE_ISSUE', 'PRESENT'),
                   ('wanted-and-seen:PUBLISH_REPORT', 'PRESENT'), ('wanted-and-seen:CLEANUP_ISSUE', 'GONE'),
                   ('wanted-and-seen:TRANSFER_ISSUE', 'PRESENT'), ('wanted-and-seen:DELIVER_FEEDBACK', 'PRESENT'),
                   ('wanted-and-seen:EDIT_FEEDBACK', 'PRESENT'), ('wanted-and-seen:RETRACT_FEEDBACK', 'PRESENT'),
                   ('wanted-and-seen:RESOLVE_FEEDBACK_THREAD', 'PRESENT'), ('wanted-and-seen:SLACK_POST', 'PRESENT'),
                   ('wanted-and-seen:SLACK_NOTICE', 'PRESENT'), ('wanted-and-seen:SLACK_JOIN', 'PRESENT'),
                   ('wanted-and-seen:SLACK_CONSENT', 'PRESENT'),
                   ('wanted-and-seen:MENTOR_EFFECT', 'PRESENT'), ('retract:wanted-and-seen:MENTOR_EFFECT', 'GONE')),
        disposition (state, started, seen) AS (
            VALUES ('ADMITTED', false, 'NOTHING'), ('EXECUTING', false, 'NOTHING'), ('EXECUTING', true, 'UNKNOWN'),
                   ('DONE', false, 'WANTED'), ('DONE', true, 'WANTED'),
                   ('UNCERTAIN', false, 'UNKNOWN'), ('UNCERTAIN', true, 'UNKNOWN'),
                   ('FAILED', false, 'NOTHING'), ('FAILED', true, 'UNKNOWN'),
                   ('CANCELLED', false, 'NOTHING'), ('CANCELLED', true, 'UNKNOWN')),
        expected AS (
            SELECT name || ':' || state || CASE WHEN started THEN ':started' ELSE '' END, state, started, wanted, 1,
                   CASE WHEN seen = 'WANTED' THEN wanted ELSE seen END
            FROM message CROSS JOIN disposition),
        actual AS (
            SELECT idempotency_key::text, state::text, write_started_at IS NOT NULL, wanted::text, wanted_revision,
                   seen::text
            FROM agent_action WHERE idempotency_key LIKE '%wanted-and-seen:%')
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded action does not have its expected state, wish or sight';
    END IF;
END
$$;
