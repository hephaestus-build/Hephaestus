package de.tum.cit.aet.hephaestus.delivery.notices;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "spi", propagate = false)
@Schema(description = "A problem for the admins of the workspace, open until Hephaestus sees the recovery")
public record WorkspaceNoticeDTO(
        @NonNull IntegrationKind tool,
        @NonNull ConnectionProblemType cause,
        @NonNull ConnectionProblemAction action,
        @NonNull Instant openedAt,
        @Nullable Instant closedAt,

        @Schema(description = "What an admin can do about the problem. Absent for a closed notice") @Nullable
        String repair) {}
