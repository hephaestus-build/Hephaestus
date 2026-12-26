package de.tum.cit.aet.hephaestus.reviews.spi;

/** Erases the conversation results and feedback about one person in a workspace. */
public interface ConversationFeedbackErasure {
    int eraseConversationFeedbackAboutUser(long workspaceId, long aboutUserId);
}
