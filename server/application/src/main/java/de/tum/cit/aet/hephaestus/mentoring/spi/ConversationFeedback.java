package de.tum.cit.aet.hephaestus.mentoring.spi;

import java.util.Collection;
import java.util.UUID;

/** Holds feedback that an earlier conversation answer showed. */
public interface ConversationFeedback {
    /** Holds the feedback in id order against withdrawal until the transaction that admits a reply ends. */
    void shareForReply(long workspaceId, Collection<UUID> feedbackIds);
}
