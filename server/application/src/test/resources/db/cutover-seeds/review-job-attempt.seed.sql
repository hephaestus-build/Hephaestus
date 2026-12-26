-- Review jobs of the previous release, which calculated the attempt of a job from its run. They wait for their first
-- claim, wait after an attempt, run at the stop, ended, and went on in a second run. The conversion writes the number of
-- the last claim on the job: one less than the run's count of claims. The workspace is suspended, the leases are long, and no queued run is
-- available, so no server claims or recovers the jobs.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (976001, 'review-job-attempt', 'Review job attempt', 'review-job-attempt', 'ORG', 'SUSPENDED');
DO $$
DECLARE
    seeded record;
    review uuid;
    run uuid;
    measured uuid;
BEGIN
    FOR seeded IN
        SELECT * FROM (VALUES
            -- The job's number, its status, the run's state, its claims, the retries it spent, and whether it is a
            -- second run that went on after the run that measured.
            (1, 'QUEUED', 'QUEUED', 0, 0, false),
            (2, 'QUEUED', 'QUEUED', 1, 0, false),
            (3, 'QUEUED', 'QUEUED', 4, 2, false),
            (4, 'RUNNING', 'LEASED', 1, 0, false),
            (5, 'RUNNING', 'LEASED', 3, 1, false),
            (6, 'COMPLETED', 'ENDED', 2, 1, false),
            (7, 'QUEUED', 'QUEUED', 1, 0, true),
            (8, 'RUNNING', 'LEASED', 2, 0, true),
            (9, 'COMPLETED', 'ENDED', 3, 1, true),
            (10, 'CANCELLED', 'ENDED', 0, 0, false),
            (11, 'FAILED', 'ENDED', 6, 5, false)) AS jobs(n, status, state, claims, spent, went_on)
    LOOP
        review := ('00000000-0000-4000-8000-0000009760' || lpad(seeded.n::text, 2, '0'))::uuid;
        run := ('00000000-0000-4000-8000-0000009762' || lpad(seeded.n::text, 2, '0'))::uuid;
        measured := NULL;
        INSERT INTO item (id, workspace_id, kind, source_id)
        VALUES (976000 + seeded.n, 976001, 'test.item', 976000 + seeded.n);
        IF EXISTS (SELECT FROM information_schema.columns
                   WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'item_kind') THEN
            INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind, audience, item_kind)
            VALUES (review, 976001, 976000 + seeded.n, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'test.item');
        ELSE
            INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind, audience)
            VALUES (review, 976001, 976000 + seeded.n, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL');
        END IF;
        IF seeded.went_on THEN
            measured := ('00000000-0000-4000-8000-0000009763' || lpad(seeded.n::text, 2, '0'))::uuid;
            INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, lease_epoch, stop_reason,
                                   started_at, ended_at)
            VALUES (measured, 976001, 'REVIEW', 'BATCH', 'review-job-attempt:' || seeded.n, 'ENDED', 1, 'HANDED_OFF',
                    now(), now());
        END IF;
        INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                               leased_until, available_at, stop_reason, started_at, ended_at)
        VALUES (run, 976001, CASE WHEN seeded.went_on THEN 'REVIEW_COMPOSE' ELSE 'REVIEW' END, 'BATCH',
                'review-job-attempt:' || seeded.n, seeded.state, seeded.spent, seeded.claims,
                CASE WHEN seeded.state = 'LEASED' THEN now() + interval '30 days' END, now() + interval '30 days',
                CASE WHEN seeded.state = 'ENDED' THEN seeded.status END,
                CASE WHEN seeded.claims > 0 THEN now() END, CASE WHEN seeded.state = 'ENDED' THEN now() END);
        INSERT INTO review_job (id, review_id, workspace_id, run_id, handed_off_run_id, submitted_at, status,
                                processing_status, started_at, completed_at, trace_id, input, config_snapshot)
        VALUES (('00000000-0000-4000-8000-0000009761' || lpad(seeded.n::text, 2, '0'))::uuid, review, 976001, run,
                measured, now(), seeded.status, CASE WHEN seeded.state = 'ENDED' THEN 'DONE' ELSE 'NONE' END,
                CASE WHEN seeded.claims > 0 THEN now() END, CASE WHEN seeded.state = 'ENDED' THEN now() END,
                lpad('976' || seeded.n, 32, '0'), '{}', '{}');
    END LOOP;
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'review_job' AND column_name = 'attempt') THEN
        -- A release that already has the column wrote the number at the claim.
        UPDATE review_job j SET attempt = r.lease_epoch - 1
        FROM agent_run r WHERE r.id = j.run_id AND j.workspace_id = 976001;
    END IF;
END
$$;
