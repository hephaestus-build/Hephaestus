package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The version of the work that a text of a session is about, as the tool names it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SendVersions {
    private final FeedbackReviews reviews;
    private final FeedbackGate gate;
    private final Evidence evidence;

    /** @param review the review that the text tells; null for a text about the work as it is now */
    Optional<Evidence.Place> of(long workspaceId, long itemId, @Nullable UUID review) {
        return (review == null ? gate.version(workspaceId, itemId) : reviewed(workspaceId, review))
                .flatMap(version -> evidence.place(workspaceId, itemId, version.value(), version.baseVersion()));
    }

    private Optional<ItemVersion> reviewed(long workspaceId, UUID review) {
        return reviews.target(workspaceId, review)
                .filter(target -> target.itemVersion() != null)
                .map(target -> new ItemVersion(Objects.requireNonNull(target.itemVersion()), target.baseVersion()));
    }
}
