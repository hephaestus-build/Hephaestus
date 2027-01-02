package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackTargetResolver {
    private final WorkItems work;
    private final FeedbackReviews reviews;
    private final StoredWorkReads sources;
    private final Evidence evidence;

    /**
     * The same target at the place that Work knows now. Ask directly before a write that follows a wait or a call to the
     * provider: in between, the repository can get a new path, or the workspace can stop monitoring it.
     */
    public CommentTarget current(CommentTarget target) {
        var item = target.item();
        var version = target.version();
        return target.at(evidence.place(item.workspaceId(), item.itemId(), version.value(), version.baseVersion())
                .filter(place -> place.connectionId() == target.integration().connectionId()
                        && place.provider().equals(target.integration().kind().name()))
                .map(place -> new CommentTarget.Place(
                        place.serverUrl(), place.subject(), place.nativeId(), place.base(), place.head()))
                .orElse(null));
    }

    /** The work that carries the comments of the feedback, whatever its version is now. */
    public CommentTarget resolve(Feedback feedback) {
        long itemId = Objects.requireNonNull(feedback.getItemId());
        var rows = work.items(feedback.getWorkspaceId(), Set.of(itemId));
        if (rows.size() != 1 || rows.getFirst().removedAt() != null)
            throw new TargetUnavailable(FeedbackStopReason.ITEM_GONE);
        var row = rows.getFirst();
        var item = new ItemRef(feedback.getWorkspaceId(), itemId, new ItemKind(row.kind()), row.connectionId());
        var review = reviews.target(feedback.getWorkspaceId(), feedback.getReviewId())
                .orElseThrow();
        var version = new ItemVersion(Objects.requireNonNull(review.itemVersion()), review.baseVersion());
        try {
            var source = sources.require(item);
            var snapshot = source.pin(item, null);
            // A board came through no connection. Its feedback is board feedback and never reaches this resolver.
            var integration = snapshot.integration();
            if (integration == null)
                throw new IllegalStateException("Work without a connection has no copy on the work");
            var command = review.command().orElse(null);
            if (command != null
                    && (review.itemId() != itemId || !integration.kind().equals(command.kind())))
                throw new TargetUnavailable(FeedbackStopReason.RECIPIENT_UNAVAILABLE);
            return current(new CommentTarget(
                    new CommentTarget.Item(
                            item.workspaceId(), item.itemId(), item.kind().value()),
                    integration,
                    new CommentTarget.Version(version.value(), version.baseVersion()),
                    command == null ? null : command.commentId(),
                    null));
        } catch (ItemCaptureException failure) {
            switch (failure.code()) {
                case ITEM_REMOVED -> throw new TargetUnavailable(FeedbackStopReason.ITEM_GONE, failure);
                case ITEM_NOT_VISIBLE -> throw new TargetUnavailable(FeedbackStopReason.ITEM_NOT_VISIBLE, failure);
                case CONSENT_WITHHELD -> throw new TargetUnavailable(FeedbackStopReason.CONSENT_WITHHELD, failure);
                case VERSION_UNAVAILABLE ->
                    throw new TargetUnavailable(FeedbackStopReason.REVIEWED_VERSION_CHANGED, failure);
                default -> throw failure;
            }
        }
    }

    public static final class TargetUnavailable extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final FeedbackStopReason reason;

        private TargetUnavailable(FeedbackStopReason reason) {
            super("The feedback item is unavailable.");
            this.reason = reason;
        }

        private TargetUnavailable(FeedbackStopReason reason, Throwable cause) {
            super("The feedback item is unavailable.", cause);
            this.reason = reason;
        }

        public FeedbackStopReason reason() {
            return reason;
        }
    }
}
