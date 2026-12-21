package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * Cross-module port: record instance LLM governance settings changes on the auth-event trail, for the
 * reason given on {@link LlmConnectionAudit}.
 *
 * <p>Consumed through an {@code ObjectProvider}: the only implementation is
 * {@code @ConditionalOnServerRole}, while its callers load on every runtime role.
 */
public interface LlmSettingsAudit {
    void settingsChanged(boolean allowWorkspaceConnections);

    /** The models or budgets of personal conversations were replaced; {@code null} is a cleared value. */
    void personalAiChanged(
            @Nullable Long inHouseModelId,
            @Nullable Long cloudModelId,
            @Nullable BigDecimal monthlyBudgetUsd,
            @Nullable BigDecimal personMonthlyBudgetUsd);

    /**
     * The shared-model budget that a new workspace starts with was replaced: an amount, no limit, or neither when the
     * default was cleared.
     */
    void newWorkspaceBudgetChanged(@Nullable BigDecimal monthlyBudgetUsd, boolean unlimited);

    /**
     * A pool of provider capacity was created, changed, deleted or given other models.
     *
     * @param change {@code CREATED}, {@code UPDATED}, {@code DELETED} or {@code MODELS_CHANGED}
     */
    void callPoolChanged(Long poolId, String slug, String change);
}
