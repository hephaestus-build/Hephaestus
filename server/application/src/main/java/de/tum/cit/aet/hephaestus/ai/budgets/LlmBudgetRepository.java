package de.tum.cit.aet.hephaestus.ai.budgets;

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
    String ORGANIZATION =
            " WHERE organization_id = current_organization() AND workspace_id IS NULL AND purse = 'ORGANIZATION'";

    String INSTALLATION =
            "SELECT monthly_usd, origin FROM llm_budget WHERE workspace_id IS NULL AND purse = 'INSTALLATION'";

    @WorkspaceAgnostic("All calls paid by the installation take this lock before the local budget")
    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery(INSTALLATION + " FOR UPDATE")
    Optional<LlmBudget.Choice> lockInstallationBudget();

    @WorkspaceAgnostic("The installation has one limit across organizations")
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO llm_budget(id,organization_id,workspace_id,purse,monthly_usd,origin,version)
            VALUES (gen_random_uuid(),NULL,NULL,'INSTALLATION',:amount,:origin,0)
            ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE
            SET monthly_usd = excluded.monthly_usd, origin = excluded.origin, version = llm_budget.version + 1
            """)
    void chooseInstallation(@Param("amount") @Nullable BigDecimal amount, @Param("origin") @Nullable String origin);

    /**
     * Creates the row before it locks it. Without a row the calls of a new organization would lock nothing here, and the
     * usage trigger would create the row after the workspace budget. That order deadlocks with a call that finds the row.
     */
    default Optional<LlmBudget.Choice> lockOrganizationBudget() {
        addOrganizationBudget();
        return findOrganizationBudgetForUpdate();
    }

    @WorkspaceAgnostic("The organization has one budget row across its workspaces")
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO llm_budget(id,organization_id,workspace_id,purse,version)
            VALUES (gen_random_uuid(),current_organization(),NULL,'ORGANIZATION',0)
            ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO NOTHING
            """)
    void addOrganizationBudget();

    @WorkspaceAgnostic("Every workspace and every personal call of the organization shares this limit")
    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("SELECT monthly_usd, origin FROM llm_budget" + ORGANIZATION + " FOR UPDATE")
    Optional<LlmBudget.Choice> findOrganizationBudgetForUpdate();

    /** Without an amount the organization sets no limit of its own. The row keeps the month's totals. */
    @WorkspaceAgnostic("The organization has one limit across its workspaces")
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO llm_budget(id,organization_id,workspace_id,purse,monthly_usd,version)
            VALUES (gen_random_uuid(),current_organization(),NULL,'ORGANIZATION',:amount,0)
            ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE
            SET monthly_usd = excluded.monthly_usd, version = llm_budget.version + 1
            """)
    void chooseOrganization(@Param("amount") @Nullable BigDecimal amount);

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
            COALESCE(CAST(:at AS timestamptz), clock_timestamp()) AT TIME ZONE 'UTC')::date AS first_day) m
            WHERE b.workspace_id IS NULL AND b.purse = 'INSTALLATION'
            """;

    @WorkspaceAgnostic("Shared models count toward the installation total across organizations")
    @NativeQuery(INSTALLATION_BALANCE)
    Optional<LlmBudget.Balance> installationBalance(@Param("at") @Nullable Instant at);

    @WorkspaceAgnostic("The organization's total covers all its workspaces and personal calls")
    @NativeQuery(BALANCE + " FROM llm_budget" + MONTH + """
            COALESCE(CAST(:at AS timestamptz), clock_timestamp()) AT TIME ZONE 'UTC')::date AS first_day) m
            """ + ORGANIZATION)
    Optional<LlmBudget.Balance> organizationBalance(@Param("at") @Nullable Instant at);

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
