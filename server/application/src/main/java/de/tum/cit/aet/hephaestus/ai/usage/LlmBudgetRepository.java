package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface LlmBudgetRepository extends JpaRepository<LlmBudget, UUID> {
    String INSTALLATION =
            "SELECT monthly_usd, origin FROM llm_budget WHERE workspace_id IS NULL AND purse = 'INSTALLATION'";

    @WorkspaceAgnostic("Only calls of the installation take this lock")
    @NativeQuery(INSTALLATION + " FOR UPDATE")
    Optional<LlmBudget.Choice> lockInstallationBudget();

    String BALANCE = """
            SELECT b.purse, b.monthly_usd, b.origin,
                   CASE WHEN b.month_start = m.first_day THEN b.confirmed_usd ELSE 0 END AS confirmed_usd,
                   CASE WHEN b.month_start = m.first_day THEN b.upper_bound_usd ELSE 0 END AS upper_bound_usd,
                   CASE WHEN b.month_start = m.first_day THEN b.open_usd ELSE 0 END AS open_usd,
                   CASE WHEN b.month_start = m.first_day THEN b.unmeasured_calls ELSE 0 END AS unmeasured_calls,
                   b.month_start = m.first_day AND b.unknown_calls > 0 AS unknown
            """;
    String MONTH = " b CROSS JOIN (SELECT date_trunc('month', ";
    String CURRENT = BALANCE + " FROM public.llm_workspace_budgets(:workspaceId, NULL)" + MONTH + """
            clock_timestamp() AT TIME ZONE 'UTC')::date AS first_day) m
            """;

    @NativeQuery(CURRENT + " WHERE b.workspace_id = :workspaceId")
    List<LlmBudget.Balance> balances(@Param("workspaceId") long workspaceId);

    @NativeQuery(
            "SELECT purse FROM public.llm_workspace_budgets(:workspaceId, :purse) WHERE workspace_id = :workspaceId")
    Optional<String> lockBudget(@Param("workspaceId") long workspaceId, @Param("purse") String purse);

    @NativeQuery(CURRENT + " WHERE b.workspace_id = :workspaceId AND b.purse = :purse")
    Optional<LlmBudget.Balance> balance(@Param("workspaceId") long workspaceId, @Param("purse") String purse);

    String INSTALLATION_BALANCE = BALANCE + " FROM llm_budget" + MONTH + """
            CAST(:at AS timestamptz) AT TIME ZONE 'UTC')::date AS first_day) m
            WHERE b.workspace_id IS NULL AND b.purse = 'INSTALLATION'
            """;

    @WorkspaceAgnostic("Only model tests and report drafts of the installation")
    @NativeQuery(INSTALLATION_BALANCE)
    Optional<LlmBudget.Balance> installationBalance(@Param("at") Instant at);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO llm_budget(id, workspace_id, purse, monthly_usd, origin, version)
            VALUES (gen_random_uuid(), :workspaceId, :purse, :amount, :origin, 0)
            ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE
            SET monthly_usd = excluded.monthly_usd, origin = excluded.origin, version = llm_budget.version + 1
            """)
    void choose(
            @Param("workspaceId") long workspaceId,
            @Param("purse") String purse,
            @Param("amount") @Nullable BigDecimal amount,
            @Param("origin") @Nullable String origin);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("DELETE FROM llm_budget WHERE workspace_id = :workspaceId")
    void deleteWorkspaceBudgets(@Param("workspaceId") long workspaceId);
}
