package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCause;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewQuestion;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * @param occasions for an event review, the names of every occasion that joined its quiet window, the event's own
 *     included; they select the practices. Empty for any other origin.
 * @param coalesced for an event review, the older occasions of its quiet window, which its review coalesces
 * @param commentAnswer for a request made by a comment on the work, the comment to answer
 * @param practiceIds for a trial, the one practice that it tries
 * @param workflows the keys of the Workflows that the review runs; empty for each one that its work and its event start
 * @param practiceVersionId for a trial, the version it tries, which need not be current; null tries the current one
 * @param testWorkflow the exact Workflow version to test, including a draft. An absent selection uses the one matching active Workflow.
 * @param requestedById the person who asks; null for an event, a batch, and a request {@linkplain #bySession() by a
 *     session}
 * @param cause what asked for the review, when it is not the event, the batch or the person of this request
 * @param question what the review is asked to look at again
 * @param guard runs in the transaction that stores the review, after its locks, and throws to store nothing
 * @param audience who reads the review (ADR 0167 decision 3). By default a trial is operational and an item review is personal.
 */
@Builder(toBuilder = true)
public record ReviewRequest(
        long workspaceId,
        long itemId,
        ReviewKind kind,
        @Nullable ItemVersion version,
        ReviewOrigin origin,
        @Nullable UUID eventId,
        @Nullable Long requestedById,
        @Nullable UUID batchId,
        @Nullable UUID requestKey,
        @Nullable String requestDigest,
        List<Long> practiceIds,
        List<String> workflows,
        Set<EventType> occasions,
        Set<UUID> coalesced,
        @Nullable CommentAnswer commentAnswer,
        @Nullable Long practiceVersionId,
        @Nullable TestWorkflow testWorkflow,
        @Nullable ReviewAudience audience,
        @Nullable OccasionClaim claim,
        @Nullable ReviewCause cause,
        @Nullable ReviewQuestion question,
        @Nullable Runnable guard) {
    public record TestWorkflow(String key, long versionId) {}

    /** The due occasion can be an older member of the window that starts this review. */
    public record OccasionClaim(UUID id, UUID token) {}

    /** The comment that asked, and its thread as the integration names it for a reply. */
    public record CommentAnswer(
            IntegrationKind kind, long commentId, @Nullable String thread) {}

    public ReviewRequest {
        practiceIds = practiceIds == null ? List.of() : List.copyOf(practiceIds);
        workflows = workflows == null ? List.of() : List.copyOf(workflows);
        occasions = occasions == null ? Set.of() : Set.copyOf(occasions);
        coalesced = coalesced == null ? Set.of() : Set.copyOf(coalesced);
    }

    /** Whether the session of the item asks for another look, so that no person requested the review. */
    public boolean bySession() {
        return cause != null && cause.source() == ReviewCause.Source.SESSION;
    }
}
