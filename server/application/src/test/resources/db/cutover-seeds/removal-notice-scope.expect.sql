-- Only the open and the dead removal notices have the scope of a notice.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, scope_key) AS (
            VALUES (973001::bigint, '973001:slack.T1.workspace.removal'),
                   (973002, '973001:slack.T1.workspace.removal'),
                   (973003, '973002:slack.T2.workspace'),
                   (973004, '973002:slack.T2.workspace.removal'),
                   (973005, '973002:slack.T2.workspace'),
                   (973006, '973002:slack.T2.C1'),
                   (973007, '973002:slack.T2.workspace.removal')),
        actual AS (SELECT id, scope_key::text FROM provider_event WHERE id BETWEEN 973001 AND 973007)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded Slack event does not have its expected scope';
    END IF;
END
$$;
