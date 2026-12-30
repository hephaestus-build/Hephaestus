-- The comments on the work of the previous release: a post, a readback, an edit and a removal, with open posts and removals, and completed
-- edits and readbacks. A readback has the kind of a post, and only the end of its key names it. No row is due or
-- loses its lease, so no server sends one before the check. jsonb_populate_record leaves out the columns that the table
-- does not have. A release that has the column operation stores the new kind itself.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (983110, 'work-comment-kind-983110', 'Work comment kind', 'work-comment-kind-983110', 'ORG', 'ACTIVE');
INSERT INTO agent_action
SELECT action.*
FROM (VALUES ('DELIVER_FEEDBACK', 'POST'), ('DELIVER_FEEDBACK', 'READBACK'), ('EDIT_FEEDBACK', 'EDIT'),
             ('RETRACT_FEEDBACK', 'RETRACT')) AS message (kind, operation)
CROSS JOIN (VALUES ('ADMITTED', false, NULL, 'NOTHING'), ('EXECUTING', false, NULL, 'NOTHING'),
                   ('EXECUTING', true, NULL, 'UNKNOWN'), ('DONE', true, 'COMPLETED', 'PRESENT'),
                   ('UNCERTAIN', true, 'WRITE_UNCONFIRMED', 'UNKNOWN'), ('FAILED', false, 'REJECTED', 'NOTHING'),
                   ('CANCELLED', false, 'SILENCED', 'NOTHING')) AS stored (state, started, reason, seen)
CROSS JOIN LATERAL (SELECT 'work-comment-kind:' || stored.state || CASE WHEN stored.started THEN ':started' ELSE '' END
                        || ':' || message.operation AS name) AS key
CROSS JOIN LATERAL jsonb_populate_record(NULL::agent_action, jsonb_build_object(
    'id', gen_random_uuid(), 'workspace_id', 983110, 'state', stored.state, 'operation', message.operation,
    'kind', CASE WHEN EXISTS (SELECT FROM pg_attribute WHERE attrelid = 'agent_action'::regclass
                               AND attname = 'operation' AND NOT attisdropped)
                 THEN 'WORK_COMMENT' ELSE message.kind END,
    'lane_key', 'work-target:' || key.name, 'idempotency_key', key.name, 'delivery_key', 'v0:' || key.name,
    'payload', CASE WHEN stored.reason IS NULL THEN '{}'::jsonb END, 'stop_reason', stored.reason,
    'ended_at', CASE WHEN stored.reason IS NOT NULL THEN now() END,
    'attempts', CASE WHEN stored.state = 'ADMITTED' THEN 0 ELSE 1 END, 'max_attempts', 3, 'checks', 0,
    'lease_epoch', CASE WHEN stored.state = 'ADMITTED' THEN 0 ELSE 1 END,
    'leased_until', CASE WHEN stored.state = 'EXECUTING' THEN now() + interval '1 year' END,
    'write_started_at', CASE WHEN stored.started THEN now() END,
    'next_attempt_at', now() + interval '1 year', 'created_at', now(), 'updated_at', now(),
    'wanted', 'PRESENT', 'wanted_revision', 1, 'seen', stored.seen)) AS action
WHERE message.operation NOT IN ('EDIT', 'READBACK') OR stored.reason IS NOT NULL;
