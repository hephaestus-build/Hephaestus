-- Only the membership that ended has a last end, and it is the end that the row already had.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (account_id, left_at, last_left_at) AS (
            VALUES (979621::bigint, NULL::timestamptz, NULL::timestamptz),
                   (979622, '2026-12-02T10:00:00Z', '2026-12-02T10:00:00Z'),
                   (979623, '2026-12-01T10:00:00.004Z', NULL)),
        actual AS (SELECT account_id, left_at, last_left_at FROM membership WHERE workspace_id = 979620)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The upgrade did not store exactly the last end of the seeded memberships';
    END IF;
END
$$;
