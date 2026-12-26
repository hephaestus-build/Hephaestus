package de.tum.cit.aet.hephaestus.workflows.catalog;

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

@WorkspaceAgnostic("Instance LLM settings singleton is global (app_admin-owned), not tenant-scoped.")
public interface InstanceLlmSettingsRepository extends JpaRepository<InstanceLlmSettings, Short> {
    /**
     * One row, independently patchable fields: without this lock a concurrent PATCH of the egress
     * allowlist silently re-enables workspace-supplied providers another admin just turned off.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InstanceLlmSettings s WHERE s.id = :id")
    Optional<InstanceLlmSettings> findByIdForUpdate(@Param("id") Short id);

    /**
     * The personal purse's caps, with the settings row held {@code FOR UPDATE} until the transaction ends. Every personal
     * dispatch grant and every edit of the personal assignment or caps takes this lock, so one personal debit at a time
     * reads the caps and the month's spend. Empty when the row does not exist yet: then no cap is set.
     */
    @Query(
            value = "SELECT personal_monthly_budget_usd AS shared, personal_account_monthly_budget_usd AS account"
                    + " FROM instance_llm_settings WHERE id = :id FOR UPDATE",
            nativeQuery = true)
    Optional<PersonalCaps> lockPersonalCaps(@Param("id") short id);

    /** The two caps of the personal purse; {@code null} when not set. */
    interface PersonalCaps {
        @Nullable
        BigDecimal getShared();

        @Nullable
        BigDecimal getAccount();
    }

    @Modifying
    @Query("UPDATE InstanceLlmSettings s SET s.updatedByAccountId=NULL WHERE s.updatedByAccountId=:accountId")
    int clearPersonAttribution(@Param("accountId") long accountId);
}
