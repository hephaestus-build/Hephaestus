package de.tum.cit.aet.hephaestus.work.integrations.outline.collection;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.SyncStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Admin control-plane view of one mirrored Outline collection: its catalog identity (name, urlId,
 * color, icon captured server-side), the mirror lifecycle state, and the per-collection sync
 * bookkeeping (live document count, last clean pass, last failure). This is the surface the webapp
 * collections table lists, pauses, resumes, and removes.
 */
@Schema(description = "A mirrored Outline collection with its sync state and live document count")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record OutlineCollectionDTO(
        @NonNull
        @Schema(
                description = "Internal registry row id",
                type = "string",
                pattern = "^[1-9][0-9]*$",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String id,

        @NonNull @Schema(description = "Outline collection id (UUID; the natural key)")
        String collectionId,

        @Schema(description = "Outline url id (the short slug in collection URLs)") @Nullable
        String urlId,

        @Schema(description = "Collection color as configured in Outline") @Nullable
        String color,

        @Schema(description = "Collection icon as configured in Outline") @Nullable
        String icon,

        @Schema(description = "Collection description as shown in Outline") @Nullable
        String description,

        @NonNull
        @Schema(
                description =
                        "Mirror lifecycle state (PAUSED freezes sync but keeps documents; DELETED: deleted in Outline, and its documents are cleared)")
        MirrorState state,

        @NonNull @Schema(description = "Whether a clean full pass has completed since registration or the last resume")
        SyncStatus syncStatus,

        @NonNull @Schema(description = "Live (non-tombstoned) mirrored document count")
        Long documentCount,

        @Schema(
                description =
                        "Documents upstream reported for this collection at the last enumeration (coverage denominator)")
        @Nullable
        Integer documentsUpstream,

        @Schema(description = "Exports the last pass skipped because the shared budget ran out (0 on a clean pass)")
        @Nullable
        Integer exportsSkippedForBudget,

        @Schema(description = "When this collection last completed a full reconcile pass, if any") @Nullable
        Instant lastSyncedAt,

        @Schema(description = "Last sync failure for this collection, cleared on the next clean pass") @Nullable
        String lastSyncError,

        @NonNull @Schema(description = "When the collection was registered for mirroring")
        Instant createdAt,

        @NonNull ProviderReference reference) {
    /** Projects a registry row plus its live document count into the DTO. */
    public static OutlineCollectionDTO from(OutlineCollection collection, long documentCount) {
        return new OutlineCollectionDTO(
                collection.getId().toString(),
                collection.getCollectionId(),
                collection.getUrlId(),
                collection.getColor(),
                collection.getIcon(),
                collection.getDescription(),
                collection.getState(),
                collection.getSyncStatus(),
                documentCount,
                collection.getDocumentsUpstream(),
                collection.getExportsSkippedForBudget(),
                collection.getDocumentsSyncedAt(),
                collection.getLastSyncError(),
                collection.getCreatedAt(),
                ProviderReference.Origin.connection(collection.getConnectionId(), IntegrationKind.OUTLINE, null)
                        .collection(
                                collection.getCollectionId(),
                                collection.getName(),
                                collection.getState() == MirrorState.DELETED));
    }
}
