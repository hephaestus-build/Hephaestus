-- The open review of results.sql, as a server left it at the stop, with an open model call that only its job leads to the
-- review.
SET session_replication_role = replica;
UPDATE review_practice SET status = 'RUNNING' WHERE review_id = '00000000-0000-4000-8000-0000000097e6';
INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch, leased_until, started_at)
VALUES ('00000000-0000-4000-8000-0000000097c1', 9801, 'REVIEW', 'BATCH', 'review:9871', 'LEASED', 1, 1, now(), now());
INSERT INTO review_job (id, review_id, workspace_id, submitted_at, status, trace_id, input, config_snapshot, run_id)
VALUES ('00000000-0000-4000-8000-0000000097c2', '00000000-0000-4000-8000-0000000097e6', 9801, now(), 'RUNNING', 'invented',
    '{}', '{}', '00000000-0000-4000-8000-0000000097c1');
INSERT INTO llm_usage_event (id, workspace_id, job_type, source_type, source_id, review_id, occurred_at, started_at, model_kind,
    pricing_state, initial_pricing_state, cost_usd, funding_source, call_state, run_id, lease_epoch)
VALUES ('00000000-0000-4000-8000-0000000097c5', 9801, 'PRACTICE_REVIEW', 'REVIEW_JOB', '00000000-0000-4000-8000-0000000097c2',
    NULL, now(), now(), 'CHAT', 'PRICED', 'PRICED', 0.25, 'INSTANCE', 'OPEN',
    '00000000-0000-4000-8000-0000000097c1', 1);
RESET session_replication_role;
