package de.tum.cit.aet.hephaestus.delivery.action;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One placement per comment. The lease belongs to the send, which may write several comments. */
public interface CommentPlacements {
    record Location(
            @Nullable String ref,
            @Nullable String url,
            @Nullable String thread) {}

    record Receipt(
            long workspaceId,
            UUID copyId,
            UUID ownerId,
            String wanted,
            String seen,
            String state,
            @Nullable String readback,
            @Nullable String lastError,
            @Nullable String stopReason,
            @Nullable Instant writeStartedAt,
            @Nullable Instant writeSentAt,
            @Nullable String writeKey,
            @Nullable String writeMarker,
            @Nullable String externalRef,
            @Nullable String externalUrl,
            @Nullable String threadRef,
            @Nullable String editedRef,
            @Nullable String editedUrl,
            @Nullable String observedKey,
            @Nullable String observedMarker,
            @Nullable Instant postedAt) {}

    Map<UUID, Receipt> read(long workspaceId, UUID[] ids, boolean lock);

    void create(Receipt receipt);

    void erase(long workspaceId, UUID[] ids);

    void mark(long workspaceId, UUID id, String marker);

    void locate(long workspaceId, UUID id, CommentPlacements.Location location, String marker, String key);

    int recoverPosted(long workspaceId, UUID ownerId, UUID copyId, DeliveryMarkers.Marker marker, Instant observedAt);

    interface Writes {
        int beginWrite(
                long workspaceId,
                UUID ownerId,
                UUID copyId,
                Instant startedAt,
                @Nullable String editedRef,
                @Nullable String editedUrl);

        int nameEditedComment(
                long workspaceId, UUID ownerId, UUID copyId, String editedRef, @Nullable String editedUrl);

        int recordWriteSent(long workspaceId, UUID ownerId, Instant at);

        int recordUnrecordedWriteSent(long workspaceId, UUID ownerId, Instant at);

        int confirmPosted(
                long workspaceId, UUID ownerId, UUID copyId, Instant postedAt, CommentPlacements.Location location);

        int recordAbsent(long workspaceId, UUID ownerId, UUID copyId, String error);

        int recordNotWritten(long workspaceId, UUID ownerId, UUID copyId, String error);

        int planRefused(long workspaceId, UUID ownerId, UUID copyId, boolean removed);
    }

    interface Plans {
        int withholdNotWritten(long workspaceId, UUID ownerId, UUID copyId);

        int withholdPlanned(long workspaceId, UUID ownerId);

        int withholdCopy(long workspaceId, UUID ownerId, UUID copyId);

        int withholdUnwritten(long workspaceId, UUID ownerId, UUID copyId);

        int recordPlannedError(long workspaceId, UUID ownerId, Collection<UUID> copyIds, @Nullable String detail);

        int failUnstarted(long workspaceId, UUID ownerId, boolean keepDeleted);

        int retryNotWritten(long workspaceId, UUID ownerId, UUID[] removed);

        int restoreUnsent(long workspaceId, UUID ownerId, Collection<UUID> ids);
    }

    interface Corrections {
        void wish(long workspaceId, UUID ownerId, Collection<UUID> removed);

        void remove(long workspaceId, UUID ownerId, Collection<UUID> ids, Collection<UUID> removed);

        int oweRemoval(long workspaceId, UUID ownerId, UUID copyId);

        void askCorrectionAgain(long workspaceId, UUID ownerId, Collection<UUID> copyIds);

        void requestRestore(long workspaceId, UUID ownerId);

        int recordError(
                long workspaceId,
                UUID ownerId,
                UUID copyId,
                @Nullable String reason,
                @Nullable String readback,
                @Nullable String error);

        int confirmCorrection(long workspaceId, UUID ownerId, UUID copyId, String state);
    }

    void removed(long workspaceId, UUID[] ids, Collection<String> references);
}
