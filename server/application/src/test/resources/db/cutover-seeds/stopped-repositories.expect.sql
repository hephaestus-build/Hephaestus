-- No repository proves which connection owns these stops. Keep the exclusion and clear its receipt.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (workspace_id, server_url, native_id, receipt, connection_id, included) AS (
            VALUES (972801::bigint, 'https://gitlab.com', 701::bigint, NULL::uuid, NULL::bigint, false),
                   (972801, 'https://gitlab.com', 702, NULL, NULL, false),
                   (972802, 'https://gitlab.com', 701, NULL, NULL, false)),
        actual AS (
            SELECT s.workspace_id, p.server_url::text, s.native_id, s.receipt, s.connection_id, s.included
            FROM gitlab.stopped_project s JOIN identity_provider p ON p.id = s.provider_id
            WHERE s.workspace_id BETWEEN 972801 AND 972803)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded stop lost its source or retained an unverified receipt';
    END IF;
    IF (SELECT count(*) FROM connection
        WHERE id BETWEEN 972801 AND 972803 AND NOT jsonb_exists(config, 'projectExclusions')) <> 3 THEN
        RAISE EXCEPTION 'The settings of a seeded connection still name stopped projects';
    END IF;
END
$$;
