package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;

/** Erase derived conversation rows within the workspace; select threads by source id and people by developer id. */
public interface ConversationFeedbackErasure {
    int eraseForThreads(long workspaceId, Collection<Long> slackThreadIds);

    /**
     * As {@link #eraseForThreads}, when the threads reach the end of their retention: the answers that showed feedback
     * from their results stay, because each has its own retention.
     */
    int expireForThreads(long workspaceId, Collection<Long> slackThreadIds);

    int eraseConversationFeedbackAboutUser(long workspaceId, long aboutUserId);
}
