INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (975601, 'trial-kind', 'Trial kind', 'trial-kind', 'ORG', 'SUSPENDED');
INSERT INTO item (id, workspace_id, kind, source_id) VALUES (975601, 975601, 'test.item', 975601);

-- A release after the conversion already writes TRIAL.
INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason,
                    ordered_at, completed_at, version_kind, audience, report)
SELECT ('00000000-0000-4000-8000-00000097560' || n)::uuid, 975601, 975601,
       CASE WHEN n = 4 OR NOT EXISTS (
           SELECT FROM pg_constraint WHERE conrelid='public.review'::regclass
             AND conname='ck_review_kind' AND pg_get_constraintdef(oid) LIKE '%TRIAL%'
       ) THEN 'ITEM' ELSE 'TRIAL' END,
       'test:1', CASE WHEN n = 4 THEN 'REQUEST' ELSE 'TRIAL' END, state, reason,
       now(), CASE WHEN n <> 1 THEN now() END, 'ITEM_REVISION',
       CASE WHEN n = 4 THEN 'PERSONAL' ELSE 'OPERATIONAL' END, CASE WHEN n = 3 THEN '{}'::jsonb END
FROM (VALUES (1, 'QUEUED', NULL), (2, 'PARTIAL', 'RESULT_WITHHELD'),
             (3, 'COMPLETE', NULL), (4, 'COMPLETE', NULL)) AS trials(n, state, reason);

-- The queued trial has a job. Its run waits until after the upgrade test.
INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, available_at)
VALUES ('00000000-0000-4000-8000-000000975605', 975601, 'REVIEW', 'INTERACTIVE',
        'review:00000000-0000-4000-8000-000000975601', now() + interval '30 days');
INSERT INTO review_job (id, workspace_id, review_id, run_id, submitted_at, trace_id, input, config_snapshot)
VALUES (gen_random_uuid(), 975601, '00000000-0000-4000-8000-000000975601',
        '00000000-0000-4000-8000-000000975605', now(), '00000000000000000000000000975601', '{}', '{}');
