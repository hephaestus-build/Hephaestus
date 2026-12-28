-- Each known outcome and each measurement's end moved into its columns, and the rest of the output stayed. An output with
-- nothing left is NULL. An unreadable outcome is none, and a measurement without a readable status failed.
-- The change set that removes the team projects renames outcome 19, and team-projects.expect.sql checks that.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (n, outcome, status, error, output) AS (
            VALUES (1, 'WORKSPACE_REFUSED', NULL, NULL,
                    '{"reasonCode": "WORKSPACE_BUDGET_EXCEEDED", "details": {"limit": 1024}}'::jsonb),
                   (2, 'INSUFFICIENT_EVIDENCE', NULL, NULL, NULL),
                   (3, 'COMPOSITION_UNCONFIRMED', NULL, NULL, NULL),
                   (4, 'PROVIDER_UNAVAILABLE', NULL, NULL, NULL),
                   (5, 'AUTHORITY_CHANGED', NULL, NULL, NULL),
                   (6, NULL, 'TIMED_OUT', 'The container timed out.', '{"rawOutput": "a report"}'),
                   (7, NULL, 'FAILED', 'The container exited with code 1.', '{"rawOutput": "a report"}'),
                   (8, 'COMPOSITION_UNCONFIRMED', 'TIMED_OUT', 'The container timed out.',
                    '{"rawOutput": "a report", "exitCode": 124}'),
                   (9, NULL, NULL, NULL, '{"rawOutput": "a report", "exitCode": 0}'),
                   (10, NULL, NULL, NULL, NULL),
                   (11, NULL, NULL, NULL, '{"rawOutput": "a report"}'),
                   (12, NULL, NULL, NULL, NULL),
                   (13, NULL, NULL, NULL, NULL),
                   (14, NULL, 'FAILED', 'It stopped.', '{"rawOutput": "a report"}'),
                   (15, NULL, 'FAILED', NULL, NULL),
                   (16, NULL, NULL, NULL, NULL),
                   (17, NULL, NULL, NULL, '{}'),
                   (18, 'PRACTICES_DISABLED', NULL, NULL, NULL),
                   (19, 'TEAM_AI_NOT_PERMITTED', NULL, NULL, NULL)),
        actual AS (
            SELECT right(id::text, 2)::int, replace(outcome, 'BOARD_REVIEWS_OFF', 'TEAM_AI_NOT_PERMITTED'), measured_status::text, measured_error, output
            FROM review_job
            WHERE workspace_id = 975001)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded review jobs did not keep their outcome, their measurement and their report';
    END IF;
END
$$;
