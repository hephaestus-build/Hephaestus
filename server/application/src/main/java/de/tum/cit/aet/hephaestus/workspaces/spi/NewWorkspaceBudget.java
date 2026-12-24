package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * The shared-model budget that a new workspace starts with: an amount, no limit, or {@link #NOT_SET}, which leaves the
 * new workspace without a choice. The budget of the workspace's own provider never has a default.
 *
 * @param amountUsd the monthly limit in USD; {@code 0} pauses paid calls
 * @param noLimit whether the default is no limit; never beside an amount
 */
public record NewWorkspaceBudget(@Nullable BigDecimal amountUsd, boolean noLimit) {
    public static final NewWorkspaceBudget NOT_SET = new NewWorkspaceBudget(null, false);

    public NewWorkspaceBudget {
        if (amountUsd != null && noLimit) {
            throw new IllegalArgumentException("A default budget is an amount or no limit, not both");
        }
    }

    public boolean isSet() {
        return amountUsd != null || noLimit;
    }
}
