package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.usage.LlmUnmeasuredUsageDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "The monthly AI limit of the organization and what counts toward it in the current month")
public record OrganizationLlmBudgetDTO(
        @Nullable
        @Schema(
                description = "Limit in USD for all workspaces and personal conversations of the organization."
                        + " Absent = the organization sets no limit of its own.")
        BigDecimal monthlyBudgetUsd,

        @NonNull @Schema(description = "Confirmed cost in USD, for shared models and for providers of a workspace.")
        BigDecimal confirmedCostUsd,

        @NonNull @Schema(description = "Calls that count at their upper bound.")
        LlmUnmeasuredUsageDTO unmeasured,

        @NonNull @Schema(description = "True if a call has neither a price nor an upper bound.")
        Boolean unknown,

        @NonNull @Schema(description = "Whether the limit pauses paid work now.")
        Boolean paused,

        @NonNull @Schema(description = "When the next month starts, in UTC.")
        Instant resetsAt) {}
