package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetOrigin;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

public final class BudgetFixtures {
    private BudgetFixtures() {}

    public static void installation(JdbcTemplate jdbc, @Nullable BigDecimal limit) {
        jdbc.update("""
                INSERT INTO llm_budget(id, organization_id, purse, monthly_usd, origin, version)
                VALUES (gen_random_uuid(), NULL, 'INSTALLATION', ?, 'ADMIN', 0)
                ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE
                SET monthly_usd = excluded.monthly_usd, origin = excluded.origin
                """, limit);
    }

    public static void choose(JdbcTemplate jdbc, long workspace, String purse, @Nullable BigDecimal limit) {
        WorkspaceTestFixtures.inWorkspace(
                jdbc, workspace, bound -> bound.update("""
                INSERT INTO llm_budget(id, workspace_id, purse, monthly_usd, origin, version)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, 0)
                ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE
                SET monthly_usd = excluded.monthly_usd, origin = excluded.origin
                """, workspace, purse, limit, limit == null ? "ADMIN" : null));
    }

    public static @Nullable BigDecimal limit(JdbcTemplate jdbc, long workspace, String purse) {
        return jdbc.queryForObject(
                "SELECT monthly_usd FROM public.llm_workspace_budgets(?, NULL) WHERE purse = ?",
                BigDecimal.class,
                workspace,
                purse);
    }

    public static @Nullable LlmBudgetOrigin origin(JdbcTemplate jdbc, long workspace, String purse) {
        String origin = jdbc.queryForObject(
                "SELECT origin FROM public.llm_workspace_budgets(?, NULL) WHERE purse = ?",
                String.class,
                workspace,
                purse);
        return origin == null ? null : LlmBudgetOrigin.valueOf(origin);
    }
}
