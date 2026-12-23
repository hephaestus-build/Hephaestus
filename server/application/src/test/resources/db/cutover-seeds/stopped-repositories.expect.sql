-- Each stop keeps its workspace, its server, its project and its receipt, and no settings of a connection name a stop.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (workspace_id, server_url, native_id, receipt) AS (
            VALUES (972801::bigint, 'https://gitlab.com', 701::bigint, '00000000-0000-4000-8000-000000972811'::uuid),
                   (972801, 'https://gitlab.com', 702, NULL),
                   (972802, 'https://gitlab.com', 701, '00000000-0000-4000-8000-000000972821')),
        actual AS (
            SELECT s.workspace_id, p.server_url::text, s.native_id, s.receipt
            FROM stopped_repository s JOIN identity_provider p ON p.id = s.provider_id
            WHERE s.workspace_id BETWEEN 972801 AND 972803)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded stops did not become exactly one row each, with their server and receipt';
    END IF;
    IF (SELECT count(*) FROM connection
        WHERE id BETWEEN 972801 AND 972803 AND NOT jsonb_exists(config, 'projectExclusions')) <> 3 THEN
        RAISE EXCEPTION 'The settings of a seeded connection still name stopped projects';
    END IF;
END
$$;
