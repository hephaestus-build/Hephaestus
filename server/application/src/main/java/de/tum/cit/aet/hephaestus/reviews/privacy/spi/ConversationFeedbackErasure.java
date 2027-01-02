package de.tum.cit.aet.hephaestus.reviews.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import org.jspecify.annotations.Nullable;

/** Erases the checks about the account and trials that copied the person, even without an account. */
public interface ConversationFeedbackErasure {
    int eraseConversationFeedbackAboutUser(
            long workspaceId, @Nullable Long aboutUserId, @Nullable PersonCopyIdentity copied);
}
