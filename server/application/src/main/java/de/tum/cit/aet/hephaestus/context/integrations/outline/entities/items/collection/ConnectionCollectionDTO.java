package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A collection that an Outline connection includes, also one that is paused")
public record ConnectionCollectionDTO(
        @NonNull @Schema(description = "ID of the collection in Outline")
        String nativeId,

        @NonNull @Schema(description = "ID of the collection in Hephaestus")
        String collectionId,

        @NonNull String name,
        @NonNull OutlineCollectionReading state,

        @Nullable @Schema(description = "One sentence about the state; absent if the state says enough")
        String reason,

        @Nullable @Schema(description = "The last time that its documents were read")
        Instant updatedAt,

        @NonNull @Schema(description = "What an admin can do with the collection now")
        List<OutlineCollectionAction> can,

        @NonNull
        @Schema(description = "Send it back to end the collection. It changes when the collection is included again")
        String version) {

    /** @param active whether the connection still reads; nothing can be done with a collection of an ended one */
    static ConnectionCollectionDTO from(OutlineCollection row, boolean active) {
        var name = row.getName();
        var state = OutlineCollectionReading.of(row);
        return new ConnectionCollectionDTO(
                row.getCollectionId(),
                Long.toString(row.getId()),
                name == null || name.isBlank() ? row.getCollectionId() : name,
                state,
                // The stored error can repeat an answer of Outline, so it stays in the log of the sync.
                switch (state) {
                    case FAILED -> "Hephaestus could not read this collection in the last sync.";
                    case NOT_FOUND -> "This collection was deleted in Outline.";
                    case IMPORTING, READING, PAUSED -> null;
                },
                row.getDocumentsSyncedAt(),
                active ? OutlineCollectionAction.of(state) : List.of(),
                Long.toString(row.getId()));
    }

    @Schema(name = "OutlineCollectionReading")
    public enum OutlineCollectionReading {
        /** Its first complete read is not finished. */
        @JsonProperty("importing")
        IMPORTING,
        @JsonProperty("reading")
        READING,
        @JsonProperty("paused")
        PAUSED,
        @JsonProperty("failed")
        FAILED,
        @JsonProperty("not_found")
        NOT_FOUND;

        private static OutlineCollectionReading of(OutlineCollection row) {
            return switch (row.getState()) {
                case DELETED -> NOT_FOUND;
                case PAUSED -> PAUSED;
                case ENABLED -> {
                    if (row.getLastSyncError() != null) yield FAILED;
                    yield row.getSyncStatus() == SyncStatus.PENDING ? IMPORTING : READING;
                }
            };
        }
    }

    @Schema(name = "OutlineCollectionAction")
    public enum OutlineCollectionAction {
        @JsonProperty("pause")
        PAUSE,
        @JsonProperty("resume")
        RESUME,
        @JsonProperty("end")
        END;

        private static List<OutlineCollectionAction> of(OutlineCollectionReading state) {
            return switch (state) {
                case IMPORTING, READING, FAILED -> List.of(PAUSE, END);
                case PAUSED -> List.of(RESUME, END);
                case NOT_FOUND -> List.of(END);
            };
        }
    }
}
