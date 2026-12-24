-- Only the two rows that hold a choice to hide are marked. No row disappears, and none changes its end.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (workspace_id, account_id, never_joined, ended) AS (
            VALUES (979600::bigint, 979601::bigint, true, true), (979600, 979602, true, true),
                   (979600, 979603, false, false), (979600, 979604, false, true), (979600, 979605, false, true),
                   (979600, 979606, false, true), (979600, 979607, false, true), (979600, 979608, false, true),
                   (979600, 979609, false, true), (979600, 979611, false, true), (979610, 979601, false, true)),
        actual AS (
            SELECT workspace_id, account_id, never_joined, left_at IS NOT NULL FROM membership
            WHERE workspace_id IN (979600, 979610))
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The upgrade did not mark exactly the seeded people who never were members';
    END IF;
END
$$;
