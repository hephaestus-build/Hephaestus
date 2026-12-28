package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.auth.web.AuthAuditController.AuthActivityDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService.SharedAdminModelDTO;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCatalog.AdminIntegrationHealthDTO;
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
        @Nullable Long visibleMemberships,
        @Nullable Boolean membershipsWithheld,
        @Nullable Long refusedWorkspaces,
        @Nullable List<WorkspaceConnectionFaultDTO> refusedConnections,
        @Nullable List<WorkspaceRepairDTO> ownerlessWorkspaces,
        @Nullable Long workspacesWithoutBudget,
        @Nullable Long installationsAwaitingApproval,
        @Nullable Long catalogUpdates,
        @Nullable Long feedbackToRetry,
        @Nullable Long feedbackToCleanUp,
        @Nullable SharedModelOverviewDTO models,
        @Nullable List<AuthActivityDTO> recentActivity) {

    record AdminWorkspaceHealthDTO(
            @NonNull List<Long> refusedWorkspaceIds,
            @NonNull List<Long> unchosenBudgetWorkspaceIds,
            @NonNull List<WorkspaceOperationalStatusDTO> workspaces) {}

    record WorkspaceRepairDTO(@NonNull Long id, @NonNull String name) {}

    record WorkspaceConnectionFaultDTO(
            @NonNull Long workspaceId,
            @NonNull String workspaceName,
            @NonNull IntegrationKind kind,
            @Nullable Instant since) {}

    record WorkspaceOperationalStatusDTO(
            @NonNull Long workspaceId,
            @NonNull List<AdminIntegrationHealthDTO> integrations,
            @Nullable Instant lastSuccessfulSyncAt) {}

    record SharedModelOverviewDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long configured,

            @NonNull List<SharedAdminModelDTO> refused,
            @Nullable BigDecimal confirmedCostUsd,
            @Nullable Boolean costUnavailable) {}
}
