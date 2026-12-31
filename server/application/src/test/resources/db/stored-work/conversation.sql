-- One earlier conversation of the first person of people.sql, for after results.sql and open-review.sql. The number 98979898 is in
-- each word that a person or Hephaestus wrote and in each id, so a search finds a word that is left and a reference that is left.
SET session_replication_role = replica;
INSERT INTO conversation (id, workspace_id, account_id, created_at, last_activity_at, slack_team_id, slack_channel_id, slack_user_id)
VALUES ('00000000-0000-4000-8000-0a0098979898', 9801, 9811, now(), now(), 'T98979898', 'D98979898', 'U98979898');
INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch, available_at,
    start_within_seconds, created_at, started_at, ended_at, stop_reason)
VALUES ('00000000-0000-4000-8000-0b0098979898', 9801, 'TURN', 'INTERACTIVE', 'conversation:00000000-0000-4000-8000-0a0098979898',
    'ENDED', 1, 1, now(), 180, now(), now(), now(), 'COMPLETED');
INSERT INTO conversation_turn (id, workspace_id, conversation_id, account_id, request_id, status, surface, attempt, run_id,
    started_at, created_at, finished_at, page_context)
VALUES ('00000000-0000-4000-8000-0c0098979898', 9801, '00000000-0000-4000-8000-0a0098979898', 9811, 'request-98979898', 'DONE',
    'SLACK', 1, '00000000-0000-4000-8000-0b0098979898', now(), now(), now(), 'Page words 98979898');
INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text, search_text, payload, turn_id,
    created_at, slack_ts, slack_post_team_id, slack_post_channel_id)
SELECT ('00000000-0000-4000-8000-0d' || seq || '098979898')::uuid, 9801, '00000000-0000-4000-8000-0a0098979898', 9811, seq, kind,
    'SLACK', kind || ' words 98979898', 'words 98979898',
    CASE WHEN kind = 'TOOL_RESULT' THEN '{"result": "Tool words 98979898"}'::jsonb END,
    CASE WHEN kind IN ('USER', 'TOOL_RESULT', 'ANSWER') THEN '00000000-0000-4000-8000-0c0098979898'::uuid END,
    now(), CASE WHEN kind IN ('USER', 'ANSWER') THEN '10' || seq || '.1' END, CASE WHEN kind = 'USER' THEN 'T98979898' END,
    CASE WHEN kind = 'USER' THEN 'D98979898' END
FROM (VALUES (1, 'USER'), (2, 'TOOL_RESULT'), (3, 'ANSWER'), (4, 'SUMMARY'), (5, 'DIGEST'), (6, 'SYSTEM')) e(seq, kind);
INSERT INTO mentor_check_in (id, account_id, request_id, goal_id, weekday, local_time, time_zone, state, revision, created_at, updated_at)
VALUES ('00000000-0000-4000-8000-0e0098979898', 9811, gen_random_uuid(), '00000000-0000-4000-8000-000000009811', 'MONDAY', '09:00',
    'Europe/Berlin', 'ACTIVE', 1, now(), now());
UPDATE review_job SET error_message = 'Error words 98979898', output = '{"text": "Output words 98979898"}'
WHERE id = '00000000-0000-4000-8000-0000000097c2';
INSERT INTO review_step (id, workspace_id, job_id, path, kind, evidence_copy_id, job_attempt, run_id, lease_epoch, workflow_digest,
    input_digest, lost_calls, status, started_at, ended_at, content, content_bytes)
VALUES ('00000000-0000-4000-8000-0f0098979898', 9801, '00000000-0000-4000-8000-0000000097c2', 'invented', 'AGENT',
    gen_random_uuid(), 1, '00000000-0000-4000-8000-0000000097c1', 1, repeat('a', 64), repeat('b', 64), 0, 'SUCCEEDED', now(), now(),
    '{"output": "Step words 98979898"}', 40);
-- What the upgrade keeps of it: the sent reply, which holds ids and no words, and the cost of the call.
INSERT INTO agent_action (id, workspace_id, subject_account_id, kind, lane_key, idempotency_key, delivery_key, max_attempts,
    next_attempt_at, created_at, updated_at, state, attempts, lease_epoch, ended_at, stop_reason, wanted, seen)
SELECT gen_random_uuid(), 9801, 9811, 'SLACK_POST', key, key, key, 3, now(), now(), now(), 'DONE', 1, 1, now(), 'COMPLETED',
    'PRESENT', 'PRESENT'
FROM (VALUES ('slack_reply:00000000-0000-4000-8000-0d1098979898')) post(key);
INSERT INTO llm_usage_event (id, workspace_id, job_type, source_type, source_id, occurred_at, started_at, model_kind, pricing_state,
    initial_pricing_state, cost_usd, funding_source, call_state, run_id, lease_epoch)
VALUES ('00000000-0000-4000-8000-0000000098d1', 9801, 'CONVERSATION', 'CONVERSATION_TURN', '00000000-0000-4000-8000-0c0098979898',
    now(), now(), 'CHAT', 'PRICED', 'PRICED', 0.25, 'INSTANCE', 'ENDED', '00000000-0000-4000-8000-0b0098979898', 1);
RESET session_replication_role;
