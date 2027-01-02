package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Monthly AI costs and budgets of the workspaces of one organization")
public record OrganizationLlmUsageReportDTO(
        @NonNull @Schema(description = "Calendar month (UTC), ISO yyyy-MM", example = "2026-07")
        String month,

        @Nullable
        @Schema(
                description = "Display-only conversion when the instance has a display currency. "
                        + "Absent = show USD only. Applies to every USD amount in this response.")
        FxRateInfoDTO fx,

        @NonNull @Schema(description = "All team workspaces, including those with no charges this month")
        List<AdminWorkspaceLlmUsageDTO> workspaces) {}
