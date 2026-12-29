package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import org.jspecify.annotations.Nullable;

/** Erases the results about the account and trials that copied the person, even without an account. */
public interface ConversationFeedbackErasure {
    int eraseConversationFeedbackAboutUser(
            long workspaceId, @Nullable Long aboutUserId, @Nullable PersonCopyIdentity copied);
}
