package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService.SharedAdminModelDTO;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailAdminController.EmailStatusDTO;
import de.tum.cit.aet.hephaestus.operations.configuration.ConfigurationFactDTO;
import de.tum.cit.aet.hephaestus.operations.release.ReleaseStatusDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

record InstanceOverviewDTO(
        @NonNull Instant checkedAt,
        @Nullable ReleaseStatusDTO release,
        @Nullable List<ConfigurationFactDTO> configuration,
        @Nullable EmailStatusDTO email,
        @Nullable Long workspaceCount,
        @Nullable Long activeWorkspaces,
        @Nullable Long refusedWorkspaces,
        @Nullable Long workspacesWithoutBudget,
        @Nullable Long installationsAwaitingApproval,
        @Nullable Long catalogUpdates,
        @Nullable Long feedbackToRetry,
        @Nullable Long feedbackToCleanUp,
        @Nullable SharedModelOverviewDTO models) {

    record AdminWorkspaceHealthDTO(
            @NonNull List<Long> refusedWorkspaceIds,
            @NonNull List<Long> unchosenBudgetWorkspaceIds) {}

    record SharedModelOverviewDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long configured,

            @NonNull List<SharedAdminModelDTO> refused,
            @Nullable BigDecimal confirmedCostUsd,
            @Nullable Boolean costUnavailable) {}
}
