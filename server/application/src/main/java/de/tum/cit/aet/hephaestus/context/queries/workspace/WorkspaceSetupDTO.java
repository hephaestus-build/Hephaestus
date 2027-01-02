package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkspaceSetupDTO(
        @Schema(description = "Whether no source is ready. Only workspace admins and owners receive setup details.")
        @Nullable
        Boolean open,

        @Nullable List<WorkSourceDTO> sources) {

    public record WorkSourceDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean active,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean usable,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean selected,

            @Nullable Boolean firstRead,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean failed,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean ready,

            @NonNull ProviderReference reference) {}
}
