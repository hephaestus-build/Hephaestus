package de.tum.cit.aet.hephaestus.delivery.action;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class StoredCommentPlacements
        implements CommentPlacements, CommentPlacements.Writes, CommentPlacements.Plans, CommentPlacements.Corrections {
    private final CommentPlacementRows rows;
    private final EntityManager entities;

    @Override
    public Map<UUID, Receipt> read(long workspaceId, UUID[] ids, boolean lock) {
        if (ids.length == 0) return Map.of();
        if (lock) rows.hold(workspaceId, ids);
        // A later read in this transaction must see native updates, without detaching the owner of the send.
        var found = rows.receipts(workspaceId, ids);
        found.forEach(entities::detach);
        return found.stream().collect(Collectors.toMap(CommentPlacement::getCopyId, CommentPlacement::receipt));
    }

    @Override
    public void create(Receipt receipt) {
        rows.insert(receipt);
    }

    @Override
    public void erase(long workspaceId, UUID[] ids) {
        if (ids.length != 0 && rows.erase(workspaceId, ids).size() != ids.length)
            throw new IllegalStateException("A comment lost its placement before erasure.");
    }

    @Override
    public void mark(long workspaceId, UUID id, String marker) {
        if (rows.mark(workspaceId, id, marker) != 1)
            throw new IllegalStateException("Only a planned comment can take a marker.");
    }

    @Override
    public void locate(long workspaceId, UUID id, CommentPlacements.Location location, String marker, String key) {
        if (rows.locate(workspaceId, id, location, marker, key) != 1)
            throw new IllegalStateException("The observed comment was not planned.");
    }

    @Override
    public void wish(long workspaceId, UUID ownerId, Collection<UUID> removed) {
        rows.wish(workspaceId, ownerId, removed.toArray(UUID[]::new));
    }

    @Override
    public void remove(long workspaceId, UUID ownerId, Collection<UUID> ids, Collection<UUID> removed) {
        rows.remove(workspaceId, ownerId, ids, removed.toArray(UUID[]::new));
    }

    @Override
    public int oweRemoval(long workspaceId, UUID ownerId, UUID copyId) {
        return rows.oweRemoval(workspaceId, ownerId, copyId);
    }

    @Override
    public int beginWrite(
            long workspaceId,
            UUID ownerId,
            UUID copyId,
            Instant startedAt,
            @Nullable String editedRef,
            @Nullable String editedUrl) {
        return rows.beginWrite(workspaceId, ownerId, copyId, startedAt, editedRef, editedUrl);
    }

    @Override
    public int nameEditedComment(
            long workspaceId, UUID ownerId, UUID copyId, String editedRef, @Nullable String editedUrl) {
        return rows.nameEditedComment(workspaceId, ownerId, copyId, editedRef, editedUrl);
    }

    @Override
    public int confirmPosted(
            long workspaceId, UUID ownerId, UUID copyId, Instant postedAt, CommentPlacements.Location location) {
        return rows.confirmPosted(workspaceId, ownerId, copyId, postedAt, location);
    }

    @Override
    public int recoverPosted(
            long workspaceId, UUID ownerId, UUID copyId, DeliveryMarkers.Marker marker, Instant observedAt) {
        return rows.recoverPosted(workspaceId, ownerId, copyId, marker, observedAt);
    }

    @Override
    public int recordAbsent(long workspaceId, UUID ownerId, UUID copyId, String error) {
        return rows.recordAbsent(workspaceId, ownerId, copyId, error);
    }

    @Override
    public int recordNotWritten(long workspaceId, UUID ownerId, UUID copyId, String error) {
        return rows.recordNotWritten(workspaceId, ownerId, copyId, error);
    }

    @Override
    public int recordUnrecordedWriteSent(long workspaceId, UUID ownerId, Instant at) {
        return rows.recordUnrecordedWriteSent(workspaceId, ownerId, at);
    }

    @Override
    public int recordWriteSent(long workspaceId, UUID ownerId, Instant at) {
        return rows.recordWriteSent(workspaceId, ownerId, at);
    }

    @Override
    public int planRefused(long workspaceId, UUID ownerId, UUID copyId, boolean removed) {
        return rows.planRefused(workspaceId, ownerId, copyId, removed);
    }

    @Override
    public int withholdNotWritten(long workspaceId, UUID ownerId, UUID copyId) {
        return rows.withholdNotWritten(workspaceId, ownerId, copyId);
    }

    @Override
    public int withholdPlanned(long workspaceId, UUID ownerId) {
        return rows.withholdPlanned(workspaceId, ownerId);
    }

    @Override
    public int retryNotWritten(long workspaceId, UUID ownerId, UUID[] removed) {
        return rows.retryNotWritten(workspaceId, ownerId, removed);
    }

    @Override
    public void askCorrectionAgain(long workspaceId, UUID ownerId, Collection<UUID> copyIds) {
        rows.askCorrectionAgain(workspaceId, ownerId, copyIds);
    }

    @Override
    public void requestRestore(long workspaceId, UUID ownerId) {
        rows.requestRestore(workspaceId, ownerId);
    }

    @Override
    public int recordError(
            long workspaceId,
            UUID ownerId,
            UUID copyId,
            @Nullable String reason,
            @Nullable String readback,
            @Nullable String error) {
        return rows.recordError(workspaceId, ownerId, copyId, reason, readback, error);
    }

    @Override
    public int confirmCorrection(long workspaceId, UUID ownerId, UUID copyId, String state) {
        return rows.confirmCorrection(workspaceId, ownerId, copyId, state);
    }

    @Override
    public int withholdCopy(long workspaceId, UUID ownerId, UUID copyId) {
        return rows.withholdCopy(workspaceId, ownerId, copyId);
    }

    @Override
    public int withholdUnwritten(long workspaceId, UUID ownerId, UUID copyId) {
        return rows.withholdUnwritten(workspaceId, ownerId, copyId);
    }

    @Override
    public int recordPlannedError(long workspaceId, UUID ownerId, Collection<UUID> copyIds, @Nullable String detail) {
        return rows.recordPlannedError(workspaceId, ownerId, copyIds, detail);
    }

    @Override
    public int failUnstarted(long workspaceId, UUID ownerId, boolean keepDeleted) {
        return rows.failUnstarted(workspaceId, ownerId, keepDeleted);
    }

    @Override
    public int restoreUnsent(long workspaceId, UUID ownerId, Collection<UUID> ids) {
        return rows.restoreUnsent(workspaceId, ownerId, ids);
    }

    @Override
    public void removed(long workspaceId, UUID[] ids, Collection<String> references) {
        if (ids.length == 0 || references.isEmpty()) return;
        rows.hold(workspaceId, ids);
        rows.removed(workspaceId, ids, references);
    }
}
