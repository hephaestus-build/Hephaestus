-- Each amount stays, zero included, and each empty budget is no limit that no person chose.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, instance_usd, instance_origin, own_provider_usd, own_provider_origin) AS (
            VALUES (979611::bigint, NULL::numeric, 'UPGRADE', NULL::numeric, 'UPGRADE'),
                   (979612::bigint, 25.00::numeric, NULL, NULL::numeric, 'UPGRADE'),
                   (979613::bigint, NULL::numeric, 'UPGRADE', 0.00::numeric, NULL),
                   (979614::bigint, 10.00::numeric, NULL, 5.50::numeric, NULL)),
        actual AS (
            SELECT s.workspace_id, s.monthly_usd, s.origin::text, o.monthly_usd, o.origin::text
            FROM llm_budget s JOIN llm_budget o ON o.workspace_id = s.workspace_id
            WHERE s.purse = 'INSTANCE' AND o.purse = 'WORKSPACE' AND s.workspace_id IN (SELECT id FROM expected))
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded workspaces did not keep their amounts and mark their empty budgets as no limit';
    END IF;
END
$$;
