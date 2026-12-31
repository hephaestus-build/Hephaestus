-- A pull request and a review of its parent repository use the same practice.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (974450, 'repository-reviews', 'Repository reviews', 'repository-reviews', 'ORG', 'SUSPENDED');
-- No connection reads these items, so they are ended, as the change for connections left them.
INSERT INTO item (id, workspace_id, kind, source_id, parent_id, removed_at)
VALUES (974451, 974450, 'scm.repository', 974451, NULL, now()), (974452, 974450, 'scm.pull_request', 974452, 974451, now());
INSERT INTO review_schedule (id, workspace_id, kind, lookback_days, enabled, next_run_at)
VALUES ('00000000-0000-4000-8000-000000974460', 974450, 'scm.pull_request', 1, false, now());
INSERT INTO review_batch (id, workspace_id, kind, from_at, to_at, status, pause_reason)
VALUES ('00000000-0000-4000-8000-000000974461', 974450, 'scm.pull_request', now() - interval '1 day', now(),
        'PAUSED', 'BUDGET_EXHAUSTED');
DO $$
DECLARE
    versionless boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798502432000-1');
    scans boolean := to_regclass('public.uk_review_scan_active_workspace') IS NOT NULL;
    definition jsonb := '{
        "name":"Explain why", "criteria":"Explain the purpose of the change.", "about":"AUTHOR",
        "reviewOn":{"state":{"state":["OPEN"]},"events":["scm.pull_request.opened"]},
        "reads":{"sources":[{"need":"REQUIRED","source":"scm.pull-request.core"}],"contract":"1.3.0"},
        "reviewedBy":{"by":"HEPHAESTUS","limits":[],"humanReason":null},
        "guidance":{"guide":null,"visual":null,"goingWell":null,"whyItMatters":null,"whatGoodLooksLike":null},
        "script":null, "lineNotes":false, "appliesWhen":null
    }';
    completed jsonb := jsonb_build_object('workspace_id', 974450, 'status', 'COMPLETE', 'item_version', 'v1',
        'ordered_at', now(), 'created_at', now(), 'completed_at', now(), 'rollout_revision', 0,
        'checks', '{}'::jsonb, 'cancel_requested', false);
    scan_id uuid := '00000000-0000-4000-8000-000000974464';
    job uuid := '00000000-0000-4000-8000-000000974465';
    run uuid := '00000000-0000-4000-8000-000000974466';
    finding uuid := '00000000-0000-4000-8000-000000974467';
BEGIN
    IF scans THEN
        definition := definition || '{"scan":{"itemKind":"scm.file","include":["**/*"],"exclude":[],"context":[],
            "reads":{"contract":"3.0.0","sources":[{"source":"scm.repository.tree","need":"COMPLETE"}]}}}'::jsonb;
    END IF;
    IF versionless THEN definition := definition #- '{reads,contract}' #- '{scan,reads,contract}'; END IF;
    INSERT INTO practice (id, workspace_id, slug, kind, current_version_id)
    VALUES (974453, 974450, 'explain-why', 'scm.pull_request', 974454);
    INSERT INTO practice_version (id, workspace_id, practice_id, number, definition)
    VALUES (974454, 974450, 974453, 1, definition);
    INSERT INTO review SELECT * FROM jsonb_populate_record(NULL::review, completed || '{
        "id":"00000000-0000-4000-8000-000000974462","item_id":974452,"item_kind":"scm.pull_request",
        "kind":"ITEM","origin":"REQUEST","version_kind":"ITEM_REVISION","audience":"PERSONAL"}'::jsonb);
    IF NOT scans THEN RETURN; END IF;

    INSERT INTO practice (id, workspace_id, slug, kind, current_version_id)
    VALUES (974455, 974450, 'explain-repository', 'scm.repository', 974456);
    INSERT INTO practice_version (id, workspace_id, practice_id, number, definition)
    VALUES (974456, 974450, 974455, 1, definition);
    INSERT INTO item (id, workspace_id, kind, parent_id, path, removed_at) VALUES (974457, 974450, 'scm.file', 974451, 'a.ts', now());
    INSERT INTO review_schedule (id, workspace_id, kind, budget_usd, enabled, next_run_at)
    VALUES ('00000000-0000-4000-8000-000000974458', 974450, 'scm.repository', 1, false, now());
    INSERT INTO review_batch (id, workspace_id, kind, budget_usd, status, origin, schedule_id)
    VALUES ('00000000-0000-4000-8000-000000974459', 974450, 'scm.repository', 1, 'BUDGET_EXHAUSTED', 'SCHEDULE',
            '00000000-0000-4000-8000-000000974458');
    INSERT INTO review SELECT * FROM jsonb_populate_record(NULL::review, completed || jsonb_build_object(
        'id', scan_id, 'item_id', 974451, 'item_kind', 'scm.repository', 'kind', 'SCAN', 'origin', 'SCHEDULE',
        'batch_id', '00000000-0000-4000-8000-000000974459', 'version_kind', 'REPOSITORY_COMMIT',
        'audience', 'OPERATIONAL', 'budget_usd', 1, 'report', '{}'::jsonb, 'inventory_receipt', '{}'::jsonb));

    -- The call journal and the result facts came with the review engine.
    IF to_regclass('public.review_person') IS NULL THEN RETURN; END IF;
    INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, kind, origin, status, ordered_at,
                        completed_at, version_kind, audience, report)
    VALUES ('00000000-0000-4000-8000-000000974463', 974450, 974451, 'scm.repository', 'v1', 'TRIAL', 'TRIAL',
            'COMPLETE', now(), now(), 'ITEM_REVISION', 'OPERATIONAL', '{}');
    INSERT INTO review_practice (review_id, workspace_id, practice_id, practice_version_id, status, items_listed,
                                 listing_complete, level)
    VALUES (scan_id, 974450, 974453, 974454, 'DONE', 1, true, 'MEMBER');
    INSERT INTO review_item (review_id, workspace_id, practice_id, item_id, item_kind, item_path, item_version, state)
    VALUES (scan_id, 974450, 974453, 974457, 'scm.file', 'a.ts', 'file-v1', 'JUDGED');
    INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, stop_reason, ended_at)
    VALUES (run, 974450, 'REVIEW', 'BATCH', 'review:974450', 'ENDED', 'COMPLETED', now());
    INSERT INTO review_job (id, review_id, workspace_id, status, processing_status, input, config_snapshot, trace_id,
                            submitted_at, run_id, completed_at)
    VALUES (job, scan_id, 974450, 'COMPLETED', 'DONE', '{}', '{}', repeat('f', 32), now(), run, now());
    INSERT INTO review_step (id, workspace_id, job_id, kind, evidence_copy_id, job_attempt, run_id, lease_epoch,
                             call_key, status, asked_at, started_at, ended_at, content, content_bytes)
    VALUES (gen_random_uuid(), 974450, job, 'WORKFLOW', gen_random_uuid(), 1, run, 1, repeat('a', 64), 'SUCCEEDED',
            now(), now(), now(), '{}', 2);
    INSERT INTO result (id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_kind, item_path,
                        item_version, outcome, summary, facts, recorded_at)
    VALUES (finding, 974450, scan_id, 974453, 974454, 974457, 'scm.file', 'a.ts', 'file-v1', 'NOT_MET',
            'Missing purpose', '{}', now());
    INSERT INTO problem (id, workspace_id, result_id, position, severity, summary, explanation, citations, basis)
    VALUES (gen_random_uuid(), 974450, finding, 0, 'MINOR', 'Missing purpose', 'Explain why.',
            '[{"sourcePath":"a.ts","quote":"Retry"}]', '{}');
END $$;
