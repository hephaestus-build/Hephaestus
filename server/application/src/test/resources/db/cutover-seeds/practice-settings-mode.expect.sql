-- Each workspace keeps the mode and the switch that the previous release stored, also when nobody chose a mode.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (workspace_id, default_feedback_mode, work_copy_enabled) AS (
            VALUES (979801::bigint, NULL::varchar, false),
                   (979802::bigint, 'AUTOMATIC'::varchar, true),
                   (979803::bigint, 'ON_REQUEST'::varchar, false),
                   (979804::bigint, 'OFF'::varchar, false)),
        actual AS (
            SELECT workspace_id, default_feedback_mode, work_copy_enabled FROM practice_settings
            WHERE workspace_id IN (SELECT workspace_id FROM expected))
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded workspaces did not keep their default feedback mode';
    END IF;
END
$$;
