package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemActions.ItemAction;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkActionDTO(
        @NonNull @Schema(description = "The name of the action, such as `REQUEST_REVIEW`")
        String kind,

        @Schema(
                description = "Whether the reader can take the action now. The action itself checks again",
                requiredMode = RequiredMode.REQUIRED)
        boolean allowed,

        @Nullable @Schema(description = "Why not, as one sentence for the reader; absent when the action is allowed")
        String reason) {
    static WorkActionDTO from(ItemAction action) {
        return new WorkActionDTO(action.kind(), action.allowed(), action.reason());
    }
}
