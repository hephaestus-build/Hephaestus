package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A review that somebody submitted, or an approval, or a discussion that somebody started on the changes. A tool that
 * uses the row of an erased reviewer again has no answer for it, because nobody knows whose decision it was.
 *
 * @param id the source id of its item; null for a decision that the tool keeps only on the change, which has no item
 * @param changeAuthor the author of the change, whose words its title is
 * @param commit the commit that was reviewed; null when the tool keeps none
 * @param state the state now, {@code DISMISSED} for an approval that its author withdrew
 * @param decision what a record of the review shows: the decision before a withdrawal if the tool keeps it, else the state
 * @param dismissed whether the decision does not stand any more
 */
public record StoredReview(
        @Nullable Long id,
        long nativeId,
        long changeId,
        @Nullable ProviderUser changeAuthor,
        @Nullable ProviderUser author,
        State state,
        State decision,
        boolean dismissed,
        @Nullable String body,
        @Nullable String commit,
        @Nullable String url,
        boolean authoredTextErased,
        @Nullable Instant submittedAt,
        @Nullable Instant updatedAt) {
    public enum State {
        COMMENTED,
        APPROVED,
        CHANGES_REQUESTED,
        DISMISSED,
        PENDING,
        UNKNOWN
    }
}
