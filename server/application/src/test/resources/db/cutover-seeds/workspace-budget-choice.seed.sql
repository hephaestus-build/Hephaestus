-- Team workspaces of the previous release with each kind of monthly budget: both empty, an amount for shared models
-- only, a zero amount for the own provider only, and two amounts. The previous release read an empty budget as no
-- limit. The conversion keeps each amount and marks each empty budget as no limit that no person chose. The workspaces
-- are suspended, so no job of the upgraded release works on them.
DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'workspace'
                 AND column_name = 'monthly_llm_budget_unlimited_origin') THEN
        -- A release that already has the columns wrote the upgrade's origin itself.
        INSERT INTO workspace (id, account_login, account_type, display_name, slug, status, monthly_llm_budget_usd,
                               monthly_byo_llm_budget_usd, monthly_llm_budget_unlimited_origin,
                               monthly_byo_llm_budget_unlimited_origin)
        VALUES (979611, 'budget-choice-empty', 'ORG', 'Empty budgets', 'budget-choice-empty', 'SUSPENDED', NULL, NULL,
                'UPGRADE', 'UPGRADE'),
               (979612, 'budget-choice-shared', 'ORG', 'Shared amount', 'budget-choice-shared', 'SUSPENDED', 25.00, NULL,
                NULL, 'UPGRADE'),
               (979613, 'budget-choice-zero', 'ORG', 'Zero own provider', 'budget-choice-zero', 'SUSPENDED', NULL, 0.00,
                'UPGRADE', NULL),
               (979614, 'budget-choice-both', 'ORG', 'Two amounts', 'budget-choice-both', 'SUSPENDED', 10.00, 5.50,
                NULL, NULL);
    ELSE
        INSERT INTO workspace (id, account_login, account_type, display_name, slug, status, monthly_llm_budget_usd,
                               monthly_byo_llm_budget_usd)
        VALUES (979611, 'budget-choice-empty', 'ORG', 'Empty budgets', 'budget-choice-empty', 'SUSPENDED', NULL, NULL),
               (979612, 'budget-choice-shared', 'ORG', 'Shared amount', 'budget-choice-shared', 'SUSPENDED', 25.00, NULL),
               (979613, 'budget-choice-zero', 'ORG', 'Zero own provider', 'budget-choice-zero', 'SUSPENDED', NULL, 0.00),
               (979614, 'budget-choice-both', 'ORG', 'Two amounts', 'budget-choice-both', 'SUSPENDED', 10.00, 5.50);
    END IF;
END
$$;
