-- Each workspace has one row. Its time is the time that the previous release stored, also when that is no time.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (workspace_id, catalog_installed_at) AS (
            VALUES (979701::bigint, '2026-11-03 08:15:30.123456+00'::timestamptz),
                   (979702::bigint, NULL::timestamptz),
                   (979703::bigint, '2026-10-01 12:00:00+00'::timestamptz)),
        actual AS (
            SELECT workspace_id, catalog_installed_at FROM practice_settings
            WHERE workspace_id IN (SELECT workspace_id FROM expected))
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded workspaces did not keep the time of their catalog copy';
    END IF;
END
$$;
