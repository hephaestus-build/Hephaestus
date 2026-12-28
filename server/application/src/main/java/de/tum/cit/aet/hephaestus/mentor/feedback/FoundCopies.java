package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendStateMachine;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Records as posted the copies whose comments a restore check found. The caller holds the lock of the feedback. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FoundCopies {
    private final FeedbackCopyRepository copies;
    private final CommentWishes wishes;
    private final FeedbackOutcomes outcomes;
    private final Clock clock;

    /**
     * Records the comments that an adoption found for copies that a mark or a removal request held back before their
     * edit started. The placement holds the reference until a posting receipt takes its place.
     *
     * <p>A comment that other feedback records belongs to that feedback, so it is left out. A removal request takes each
     * other found comment. A mark is about the words of this feedback, so it takes only a comment whose key names it.
     *
     * @return whether it recorded a comment. {@code row} is then detached and holds the state before the record.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordAdopted(Feedback row) {
        if (!row.getComposition().path("adopted").asBoolean(false)) return false;
        long workspaceId = row.getWorkspaceId();
        boolean changed = false;
        for (var copy : copies.lockByFeedbackId(workspaceId, row.getId())) {
            if (!copy.located() || copy.getObservedMarker() == null || !FeedbackRestoreLookup.heldBack(copy)) continue;
            if (!wishes.mayTakeBack(row, copy, copy.getRemovalAskedAt() != null)) continue;
            String nativeRef = Objects.requireNonNull(copy.getEditedRef());
            var written = DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getObservedMarker()))
                    .orElseThrow();
            changed |= record(
                    copy,
                    new DeliveryMarkers.Marker(
                            written.key(),
                            nativeRef,
                            copy.getThreadRef(),
                            written.lane(),
                            written.gen(),
                            written.part(),
                            null,
                            List.of(),
                            false));
        }
        if (changed) project(row);
        return changed;
    }

    boolean record(FeedbackCopy copy, DeliveryMarkers.Marker marker) {
        long workspaceId = copy.getWorkspaceId();
        boolean withheld = FeedbackRestoreLookup.heldBack(copy);
        if (!withheld && !FeedbackRestoreLookup.awaitsReceipt(copy)) return false;
        // A later send can have posted the copy, and a copy that was withheld before its first send has no marker.
        // The readback of a started write needs a marker on each posted copy. A restored note compares its own.
        if (withheld)
            copies.planFound(
                    copy,
                    DeliveryKeys.workMarker(
                            Objects.requireNonNull(marker.lane()),
                            Objects.requireNonNull(marker.gen()),
                            marker.key(),
                            Objects.requireNonNull(marker.part())));
        return copies.recoverPosted(workspaceId, copy.getFeedbackId(), copy.getId(), marker, clock.instant()) > 0;
    }

    void project(Feedback row) {
        var projection =
                FeedbackSendStateMachine.project(row, copies.lockByFeedbackId(row.getWorkspaceId(), row.getId()));
        outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
    }
}
