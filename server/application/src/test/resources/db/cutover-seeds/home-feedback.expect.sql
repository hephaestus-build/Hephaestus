DO $$
BEGIN
    IF (SELECT count(*) FROM feedback WHERE workspace_id = 990100) <> 3
       OR EXISTS (SELECT FROM feedback WHERE workspace_id = 990100 AND seen_at IS DISTINCT FROM delivered_at) THEN
        RAISE EXCEPTION 'The delivered feedback has the wrong read records';
    END IF;
    IF NOT EXISTS (SELECT FROM feedback_copy c JOIN comment_placement p
                       ON p.workspace_id = c.workspace_id AND p.copy_id = c.id
                   WHERE c.id = '00000000-0000-0000-0000-000000990140' AND c.workspace_id = 990100
                     AND p.state = 'POSTED' AND p.external_ref = 'provider:990140') THEN
        RAISE EXCEPTION 'The copy of feedback on the work was not preserved';
    END IF;
    IF (SELECT count(*) FROM feedback_response WHERE workspace_id = 990100) <> 3
       OR NOT EXISTS (
           SELECT FROM feedback_response
           WHERE id = '00000000-0000-0000-0000-000000990123'
             AND workspace_id = 990100 AND resolution = 'DISAGREE' AND usefulness = 'HELPFUL'
             AND comment = 'The existing test covers it'
             AND answer_id = id AND answered_at = TIMESTAMPTZ '2026-10-19 14:03:00Z'
             AND rated_at = TIMESTAMPTZ '2026-10-19 14:02:00Z' AND rating_note IS NULL
       ) THEN
        RAISE EXCEPTION 'The response acts were not preserved';
    END IF;
    IF EXISTS (SELECT FROM mentoring_plan WHERE workspace_id = 990100)
       AND NOT EXISTS (SELECT FROM mentoring_plan_version WHERE workspace_id = 990100 AND number = 1
                         AND document = '{"name":"Keep the plan"}'::jsonb) THEN
        RAISE EXCEPTION 'The published plan was not preserved';
    END IF;
END
$$;
