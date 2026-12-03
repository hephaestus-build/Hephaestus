package de.tum.cit.aet.hephaestus.conversation.spi;

import java.util.UUID;

/** An id-only invalidation published in the transaction that changes a person's own conversation. */
public record PersonalConversationChange(long accountId, UUID turnId, Kind kind) {
    public enum Kind {
        ASKED,
        TURN,
        ANSWERED
    }
}
