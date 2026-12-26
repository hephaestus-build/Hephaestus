-- Each workspace keeps the pause of sending and the count of pauses that the previous release stored.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (workspace_id, delivery_status, pause_count) AS (
            VALUES (979901::bigint, 'ACTIVE'::varchar, 0::bigint),
                   (979902::bigint, 'ACTIVE'::varchar, 2::bigint),
                   (979903::bigint, 'PAUSED'::varchar, 1::bigint),
                   (979904::bigint, 'PAUSED'::varchar, 5::bigint)),
        actual AS (
            SELECT workspace_id, delivery_status, pause_count FROM feedback_settings
            WHERE workspace_id IN (SELECT workspace_id FROM expected))
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded workspaces did not keep their pause of sending';
    END IF;
END
$$;
