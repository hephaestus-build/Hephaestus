-- Actions of the previous release: each kind of the starting schema in each state that a stopped server can leave, with
-- and without a started write. MENTOR_EFFECT also has the removal of a post, which only its key names. No row is due or
-- loses its lease, so no server sends one before the check. A release that has the change set stores the three new
-- columns itself. jsonb_populate_record leaves them out where the table does not have them. A release that has the
-- column operation stores the three kinds of a comment on the work as WORK_COMMENT. A release that no longer has
-- SLACK_REPLY_DELETE gets no row of it. The issues of reports have their own seed (report-issues.seed.sql).
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (983100, 'wanted-and-seen-983100', 'Wanted and seen', 'wanted-and-seen-983100', 'ORG', 'ACTIVE');
INSERT INTO agent_action
SELECT action.*
FROM (VALUES ('EMAIL', '', 'PRESENT', NULL), ('DELIVER_FEEDBACK', '', 'PRESENT', 983100),
             ('EDIT_FEEDBACK', '', 'PRESENT', 983100), ('RETRACT_FEEDBACK', '', 'PRESENT', 983100),
             ('RESOLVE_FEEDBACK_THREAD', '', 'PRESENT', 983100), ('SLACK_POST', '', 'PRESENT', 983100),
             ('SLACK_NOTICE', '', 'PRESENT', 983100), ('SLACK_JOIN', '', 'PRESENT', 983100),
             ('SLACK_CONSENT', '', 'PRESENT', 983100), ('SLACK_REPLY_DELETE', '', 'GONE', 983100),
             ('MENTOR_EFFECT', '', 'PRESENT', 983100), ('MENTOR_EFFECT', 'retract:', 'GONE', 983100))
         AS message (kind, prefix, wanted, workspace)
CROSS JOIN (VALUES ('ADMITTED', false, NULL), ('EXECUTING', false, NULL), ('EXECUTING', true, NULL),
                   ('DONE', false, 'COMPLETED'), ('DONE', true, 'COMPLETED'),
                   ('UNCERTAIN', false, 'WRITE_UNCONFIRMED'), ('UNCERTAIN', true, 'WRITE_UNCONFIRMED'),
                   ('FAILED', false, 'REJECTED'), ('FAILED', true, 'REJECTED'),
                   ('CANCELLED', false, 'SILENCED'), ('CANCELLED', true, 'SILENCED'))
           AS stored (state, started, reason)
LEFT JOIN (VALUES ('DELIVER_FEEDBACK', 'POST'), ('EDIT_FEEDBACK', 'EDIT'), ('RETRACT_FEEDBACK', 'RETRACT'))
          AS comment (earlier, operation)
       ON comment.earlier = message.kind
      AND EXISTS (SELECT FROM pg_attribute
                   WHERE attrelid = 'agent_action'::regclass AND attname = 'operation' AND NOT attisdropped)
CROSS JOIN LATERAL (SELECT message.prefix || 'wanted-and-seen:' || message.kind || ':' || stored.state
                        || CASE WHEN stored.started THEN ':started' ELSE '' END AS name) AS key
CROSS JOIN LATERAL jsonb_populate_record(NULL::agent_action, jsonb_build_object(
    'id', gen_random_uuid(), 'workspace_id', message.workspace, 'state', stored.state,
    'kind', CASE WHEN message.kind = 'RESOLVE_FEEDBACK_THREAD' AND to_regclass('public.thread_message') IS NOT NULL
                 THEN 'WORK_THREAD' WHEN comment.operation IS NULL THEN message.kind ELSE 'WORK_COMMENT' END,
    'operation', comment.operation,
    'lane_key', key.name, 'idempotency_key', key.name, 'delivery_key', 'v0:' || key.name,
    'payload', CASE WHEN stored.reason IS NULL THEN '{}'::jsonb END, 'stop_reason', stored.reason,
    'ended_at', CASE WHEN stored.reason IS NOT NULL THEN now() END,
    'attempts', CASE WHEN stored.state = 'ADMITTED' THEN 0 ELSE 1 END, 'max_attempts', 3, 'checks', 0,
    'lease_epoch', CASE WHEN stored.state = 'ADMITTED' THEN 0 ELSE 1 END,
    'leased_until', CASE WHEN stored.state = 'EXECUTING' THEN now() + interval '1 year' END,
    'write_started_at', CASE WHEN stored.started THEN now() END,
    'next_attempt_at', now() + interval '1 year', 'created_at', now(), 'updated_at', now(),
    'wanted', message.wanted, 'wanted_revision', 1,
    'seen', CASE WHEN stored.state = 'DONE' THEN message.wanted
                 WHEN stored.state = 'UNCERTAIN' OR stored.started THEN 'UNKNOWN' ELSE 'NOTHING' END)) AS action
WHERE message.kind <> 'SLACK_REPLY_DELETE'
   OR EXISTS (SELECT FROM pg_constraint
               WHERE conrelid = 'agent_action'::regclass AND conname = 'ck_agent_action_kind'
                 AND pg_get_constraintdef(oid) LIKE '%''SLACK_REPLY_DELETE''%');
