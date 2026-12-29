-- Ended review jobs of the previous release, which kept why a job ended (outcome) and how its measurement ended
-- (measured) as keys of the output: each outcome, a measurement that timed out and one that failed, both keys beside a
-- report, outputs without the keys, and values that no released server wrote. The conversion moves the two keys into
-- columns. The jobs are settled and the workspace is suspended, so no job of the upgraded release works on them.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (975001, 'review-job-outcome', 'Review job outcome', 'review-job-outcome', 'ORG', 'SUSPENDED');
INSERT INTO item (id, workspace_id, kind, source_id) VALUES (975001, 975001, 'test.item', 975001);
DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'item_kind') THEN
        INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason, ordered_at,
                            completed_at, version_kind, audience, item_kind)
        VALUES ('00000000-0000-4000-8000-000000975001', 975001, 975001, 'ITEM', 'test:1', 'REQUEST', 'FAILED',
                'EXECUTION_FAILED', now(), now(), 'ITEM_REVISION', 'PERSONAL', 'test.item');
    ELSE
        INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason, ordered_at,
                            completed_at, version_kind, audience)
        VALUES ('00000000-0000-4000-8000-000000975001', 975001, 975001, 'ITEM', 'test:1', 'REQUEST', 'FAILED',
                'EXECUTION_FAILED', now(), now(), 'ITEM_REVISION', 'PERSONAL');
    END IF;
    INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, lease_epoch, stop_reason, started_at,
                           ended_at)
    SELECT ('00000000-0000-4000-8000-0000009752' || lpad(n::text, 2, '0'))::uuid, 975001, 'REVIEW', 'BATCH',
           'review-job-outcome:' || n, 'ENDED', 1, 'FAILED', now(), now()
    FROM generate_series(1, 19) AS n;
    INSERT INTO review_job (id, review_id, workspace_id, run_id, submitted_at, status, processing_status, completed_at,
                            trace_id, input, config_snapshot)
    SELECT ('00000000-0000-4000-8000-0000009751' || lpad(n::text, 2, '0'))::uuid,
           '00000000-0000-4000-8000-000000975001', 975001,
           ('00000000-0000-4000-8000-0000009752' || lpad(n::text, 2, '0'))::uuid, now(), 'FAILED', 'DONE', now(),
           lpad(n::text, 32, '0'), '{}', '{}'
    FROM generate_series(1, 19) AS n;
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'review_job' AND column_name = 'outcome') THEN
        -- A release that already has the columns wrote them itself.
        UPDATE review_job j SET output = stored.output::jsonb,
                                outcome = CASE WHEN EXISTS (SELECT FROM information_schema.columns
                                        WHERE table_schema = 'public' AND table_name = 'review'
                                          AND column_name = 'audience_team_id')
                                    THEN stored.outcome ELSE replace(stored.outcome, 'TEAM_AI_NOT_PERMITTED', 'BOARD_REVIEWS_OFF') END
        FROM (VALUES
            (1, '{"reasonCode": "WORKSPACE_BUDGET_EXCEEDED", "details": {"limit": 1024}}', 'WORKSPACE_REFUSED'),
            (2, NULL, 'INSUFFICIENT_EVIDENCE'),
            (3, NULL, 'COMPOSITION_UNCONFIRMED'),
            (4, NULL, 'PROVIDER_UNAVAILABLE'),
            (5, NULL, 'AUTHORITY_CHANGED'),
            (6, '{"rawOutput": "a report"}', NULL),
            (7, '{"rawOutput": "a report"}', NULL),
            (8, '{"rawOutput": "a report", "exitCode": 124}', 'COMPOSITION_UNCONFIRMED'),
            (9, '{"rawOutput": "a report", "exitCode": 0}', NULL),
            (11, '{"rawOutput": "a report"}', NULL),
            (14, '{"rawOutput": "a report"}', NULL),
            (15, NULL, NULL),
            (17, '{}', NULL),
            (18, NULL, 'PRACTICES_DISABLED'),
            (19, NULL, 'TEAM_AI_NOT_PERMITTED')) AS stored(n, output, outcome)
        WHERE j.id = ('00000000-0000-4000-8000-0000009751' || lpad(stored.n::text, 2, '0'))::uuid;
        IF EXISTS (SELECT FROM information_schema.columns
                   WHERE table_schema = 'public' AND table_name = 'review_job' AND column_name = 'measured_status') THEN
            UPDATE review_job j SET measured_status = stored.status, measured_error = stored.error
            FROM (VALUES (6, 'TIMED_OUT', 'The container timed out.'),
                         (7, 'FAILED', 'The container exited with code 1.'),
                         (8, 'TIMED_OUT', 'The container timed out.'),
                         (14, 'FAILED', 'It stopped.'),
                         (15, 'FAILED', NULL)) AS stored(n, status, error)
            WHERE j.id = ('00000000-0000-4000-8000-0000009751' || lpad(stored.n::text, 2, '0'))::uuid;
        END IF;
    ELSE
        UPDATE review_job j SET output = stored.output::jsonb
        FROM (VALUES
            (1, '{"outcome": "WORKSPACE_REFUSED", "reasonCode": "WORKSPACE_BUDGET_EXCEEDED", "details": {"limit": 1024}}'),
            (2, '{"outcome": "INSUFFICIENT_EVIDENCE"}'),
            (3, '{"outcome": "COMPOSITION_UNCONFIRMED"}'),
            (4, '{"outcome": "PROVIDER_UNAVAILABLE"}'),
            (5, '{"outcome": "AUTHORITY_CHANGED"}'),
            (6, '{"rawOutput": "a report", "measured": {"status": "TIMED_OUT", "error": "The container timed out."}}'),
            (7, '{"rawOutput": "a report", "measured": {"status": "FAILED", "error": "The container exited with code 1."}}'),
            (8, '{"rawOutput": "a report", "exitCode": 124, "outcome": "COMPOSITION_UNCONFIRMED",
                  "measured": {"status": "TIMED_OUT", "error": "The container timed out."}}'),
            (9, '{"rawOutput": "a report", "exitCode": 0}'),
            -- 10 has no output. No released server wrote 11 to 16.
            (11, '{"rawOutput": "a report", "outcome": "ANOTHER_OUTCOME"}'),
            (12, '{"outcome": {"name": "AUTHORITY_CHANGED"}}'),
            (13, '{"measured": "TIMED_OUT"}'),
            (14, '{"rawOutput": "a report", "measured": {"error": "It stopped."}}'),
            (15, '{"measured": {"status": "COMPLETED", "error": 5}}'),
            (16, '{"outcome": null, "measured": null}'),
            (17, '{}'),
            (18, '{"outcome": "PRACTICES_DISABLED"}'),
            (19, '{"outcome": "TEAM_AI_NOT_PERMITTED"}')) AS stored(n, output)
        WHERE j.id = ('00000000-0000-4000-8000-0000009751' || lpad(stored.n::text, 2, '0'))::uuid;
    END IF;
END
$$;
