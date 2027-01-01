package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineShelves.Collected;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "OutlineCollectionRow")
public record OutlineCollectionRowDTO(
        @NonNull String id,

        @Nullable @Schema(description = "Absent if Outline gave no name")
        String name,

        @NonNull State state,

        @Nullable @Schema(description = "When all documents in it were last read; absent if that did not happen yet")
        Instant updatedAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether all documents in it were read at least once")
        boolean complete) {

    @Schema(name = "OutlineCollectionState")
    public enum State {
        ACTIVE,
        ARCHIVED,
    }

    static OutlineCollectionRowDTO from(Collected collection) {
        var reference = collection.reference();
        return new OutlineCollectionRowDTO(
                reference.id(),
                reference.title(),
                collection.archived() ? State.ARCHIVED : State.ACTIVE,
                collection.updatedAt(),
                collection.complete());
    }
}
