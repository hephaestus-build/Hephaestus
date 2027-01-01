package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Instance LLM settings singleton is global (app_admin-owned), not tenant-scoped.")
@Transactional(readOnly = true)
public interface InstanceLlmSettingsRepository extends JpaRepository<InstanceLlmSettings, Short> {
    /**
     * One row, independently patchable fields: without this lock a concurrent PATCH of the egress
     * allowlist silently re-enables workspace-supplied providers another admin just turned off.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InstanceLlmSettings s WHERE s.id = :id")
    Optional<InstanceLlmSettings> findByIdForUpdate(@Param("id") Short id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Query(
            value =
                    "SELECT monthly_usd FROM llm_budget WHERE organization_id IS NULL AND workspace_id IS NULL AND purse = 'INSTALLATION' FOR SHARE",
            nativeQuery = true)
    Optional<BigDecimal> lockInstallationLimit();

    record PersonalCaps(
            @Nullable BigDecimal shared, @Nullable BigDecimal account) {
        public static final PersonalCaps NONE = new PersonalCaps(null, null);
    }

    @Query(
            value =
                    "SELECT monthly_usd, account_limit_usd FROM llm_budget WHERE organization_id = current_organization() AND workspace_id IS NULL AND purse = 'PERSONAL'",
            nativeQuery = true)
    Optional<PersonalCaps> personalCaps();

    @Query(
            value =
                    "SELECT purse FROM llm_budget WHERE organization_id = current_organization() AND workspace_id IS NULL AND purse = 'PERSONAL' FOR UPDATE",
            nativeQuery = true)
    Optional<String> lockPersonalBudget();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO llm_budget (id, organization_id, workspace_id, purse, monthly_usd, account_limit_usd, version)
            VALUES (gen_random_uuid(), current_organization(), NULL, 'PERSONAL', :shared, :account, 0)
            ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE
            SET monthly_usd = excluded.monthly_usd, account_limit_usd = excluded.account_limit_usd,
                version = llm_budget.version + 1
            """, nativeQuery = true)
    void setPersonalCaps(@Param("shared") @Nullable BigDecimal shared, @Param("account") @Nullable BigDecimal account);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("UPDATE InstanceLlmSettings s SET s.updatedByAccountId=NULL WHERE s.updatedByAccountId=:accountId")
    int clearPersonAttribution(@Param("accountId") long accountId);
}
