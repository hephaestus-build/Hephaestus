INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (975601, 'trial-kind', 'Trial kind', 'trial-kind', 'ORG', 'SUSPENDED');
INSERT INTO item (id, workspace_id, kind, source_id) VALUES (975601, 975601, 'test.item', 975601);

-- A release after the conversion already writes TRIAL. A later release also writes the kind of the item.
DO $$
DECLARE
    seeded record;
BEGIN
    FOR seeded IN
        SELECT ('00000000-0000-4000-8000-00000097560' || n)::uuid AS id,
               CASE WHEN n = 4 OR NOT EXISTS (
                   SELECT FROM pg_constraint WHERE conrelid='public.review'::regclass
                     AND conname='ck_review_kind' AND pg_get_constraintdef(oid) LIKE '%TRIAL%'
               ) THEN 'ITEM' ELSE 'TRIAL' END AS kind,
               CASE WHEN n = 4 THEN 'REQUEST' ELSE 'TRIAL' END AS origin, state, reason,
               CASE WHEN n <> 1 THEN now() END AS completed_at,
               CASE WHEN n = 4 THEN 'PERSONAL' ELSE 'OPERATIONAL' END AS audience,
               CASE WHEN n = 3 THEN '{}'::jsonb END AS report
        FROM (VALUES (1, 'QUEUED', NULL), (2, 'PARTIAL', 'RESULT_WITHHELD'),
                     (3, 'COMPLETE', NULL), (4, 'COMPLETE', NULL)) AS trials(n, state, reason)
    LOOP
        IF EXISTS (SELECT FROM information_schema.columns
                   WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'item_kind') THEN
            INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason,
                                ordered_at, completed_at, version_kind, audience, report, item_kind)
            VALUES (seeded.id, 975601, 975601, seeded.kind, 'test:1', seeded.origin, seeded.state, seeded.reason,
                    now(), seeded.completed_at, 'ITEM_REVISION', seeded.audience, seeded.report, 'test.item');
        ELSE
            INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason,
                                ordered_at, completed_at, version_kind, audience, report)
            VALUES (seeded.id, 975601, 975601, seeded.kind, 'test:1', seeded.origin, seeded.state, seeded.reason,
                    now(), seeded.completed_at, 'ITEM_REVISION', seeded.audience, seeded.report);
        END IF;
    END LOOP;
END
$$;

-- The queued trial has a job. Its run waits until after the upgrade test.
INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, available_at)
VALUES ('00000000-0000-4000-8000-000000975605', 975601, 'REVIEW', 'INTERACTIVE',
        'review:00000000-0000-4000-8000-000000975601', now() + interval '30 days');
INSERT INTO review_job (id, workspace_id, review_id, run_id, submitted_at, trace_id, input, config_snapshot)
VALUES (gen_random_uuid(), 975601, '00000000-0000-4000-8000-000000975601',
        '00000000-0000-4000-8000-000000975605', now(), '00000000000000000000000000975601', '{}', '{}');

-- On a release with the new engine, the switch has already stopped the first trial and its job.
DO $$
BEGIN
    IF to_regclass('public.review_person') IS NOT NULL THEN
        UPDATE agent_run SET state='ENDED', ended_at=now(), stop_reason='CANCELLED'
        WHERE id='00000000-0000-4000-8000-000000975605';
        UPDATE review_job SET status='CANCELLED', completed_at=now(), processing_status='DONE',
            cancellation_reason='CONTRACT_CHANGED' WHERE workspace_id=975601;
        UPDATE review SET status='CANCELLED', completed_at=now(), stop_reason='ENGINE_CHANGED'
        WHERE id='00000000-0000-4000-8000-000000975601';
    END IF;
END $$;
