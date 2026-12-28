package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record WorkspaceSetupDTO(
        @Schema(description = "Whether no source is ready. Only workspace admins and owners receive setup details.")
        @Nullable
        Boolean open,

        @Nullable List<WorkSourceDTO> sources) {

    public record WorkSourceDTO(
            IntegrationKind provider,
            boolean active,
            boolean usable,
            boolean selected,
            @Nullable Boolean firstRead,
            boolean failed,
            boolean ready) {}
}
