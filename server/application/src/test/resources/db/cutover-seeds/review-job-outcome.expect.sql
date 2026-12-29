-- Each known outcome moved into its column, and the rest of the output stayed. An output with nothing left is NULL. An
-- unreadable outcome is none. The change set of the review engine removes the columns of a measurement's end.
-- The change set that removes the team projects renames outcome 19, and team-projects.expect.sql checks that.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (n, outcome, output) AS (
            VALUES (1, 'WORKSPACE_REFUSED',
                    '{"reasonCode": "WORKSPACE_BUDGET_EXCEEDED", "details": {"limit": 1024}}'::jsonb),
                   (2, 'INSUFFICIENT_EVIDENCE', NULL),
                   (3, 'COMPOSITION_UNCONFIRMED', NULL),
                   (4, 'PROVIDER_UNAVAILABLE', NULL),
                   (5, 'AUTHORITY_CHANGED', NULL),
                   (6, NULL, '{"rawOutput": "a report"}'),
                   (7, NULL, '{"rawOutput": "a report"}'),
                   (8, 'COMPOSITION_UNCONFIRMED',
                    '{"rawOutput": "a report", "exitCode": 124}'),
                   (9, NULL, '{"rawOutput": "a report", "exitCode": 0}'),
                   (10, NULL, NULL),
                   (11, NULL, '{"rawOutput": "a report"}'),
                   (12, NULL, NULL),
                   (13, NULL, NULL),
                   (14, NULL, '{"rawOutput": "a report"}'),
                   (15, NULL, NULL),
                   (16, NULL, NULL),
                   (17, NULL, '{}'),
                   (18, 'PRACTICES_DISABLED', NULL),
                   (19, 'TEAM_AI_NOT_PERMITTED', NULL)),
        actual AS (
            SELECT right(id::text, 2)::int, replace(outcome, 'BOARD_REVIEWS_OFF', 'TEAM_AI_NOT_PERMITTED'), output
            FROM review_job
            WHERE workspace_id = 975001)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded review jobs did not keep their outcome and their report';
    END IF;
END
$$;
