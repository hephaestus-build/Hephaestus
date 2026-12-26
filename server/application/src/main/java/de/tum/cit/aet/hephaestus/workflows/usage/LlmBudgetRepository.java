package de.tum.cit.aet.hephaestus.workflows.usage;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;

@WorkspaceAgnostic("The installation owns the single budget for model tests and drafts without a workspace.")
public interface LlmBudgetRepository extends JpaRepository<LlmBudget, String> {
    String INSTALLATION = "SELECT monthly_usd, origin FROM llm_budget WHERE purse = 'INSTALLATION'";

    @NativeQuery(INSTALLATION)
    Optional<LlmBudget.Choice> installationBudget();

    @NativeQuery(INSTALLATION + " FOR UPDATE")
    Optional<LlmBudget.Choice> lockInstallationBudget();
}
