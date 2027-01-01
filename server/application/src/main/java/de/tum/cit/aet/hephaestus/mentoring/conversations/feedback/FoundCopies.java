package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendStateMachine;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Records as posted the copies whose comments a restore check found. The caller holds the lock of the feedback. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FoundCopies {
    private final FeedbackCopyRepository copies;
    private final FeedbackOutcomes outcomes;
    private final Clock clock;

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
