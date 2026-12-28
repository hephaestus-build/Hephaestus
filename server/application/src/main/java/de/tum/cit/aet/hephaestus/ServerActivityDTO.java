package de.tum.cit.aet.hephaestus;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
record ServerActivityDTO(
        @NonNull Instant asOf,
        @NonNull List<Day> current,
        @NonNull List<Day> previous,
        @NonNull List<ConnectionFault> connectionFaults,
        @NonNull List<BudgetStop> budgetStops,
        @NonNull Queue queue,
        @NonNull Timing timing) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "ServerActivityDay")
    record Day(
            @NonNull Instant from,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long incoming,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long reviews,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long feedback,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long stoppedForBudget) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "ServerActivityConnectionFault")
    record ConnectionFault(
            long workspaceId,
            @NonNull String workspaceName,
            @NonNull IntegrationKind kind,
            @NonNull ConnectionProblemType cause,
            @NonNull ConnectionProblemAction action,
            @NonNull Instant openedAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Instant closedAt) {}

    @Schema(name = "ServerActivityBudgetStop")
    record BudgetStop(
            @NonNull Instant day, long workspaceId, @NonNull String workspaceName) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "ServerActivityQueue")
    record Queue(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long waiting,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long running,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long heldForBudget,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Instant oldestWaitingSince) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "ServerActivityTiming")
    record Timing(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Long samples,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Double medianSeconds,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Double queueShare,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Double preparationShare,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Double executionShare) {}
}
