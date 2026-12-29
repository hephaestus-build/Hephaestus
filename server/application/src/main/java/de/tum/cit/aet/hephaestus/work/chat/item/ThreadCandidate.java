package de.tum.cit.aet.hephaestus.work.chat.item;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record ThreadCandidate(
        long workspaceId,
        long threadId,
        String channelId,
        @Nullable String channelName,
        String threadTs,
        @Nullable Instant lastMessageAt,
        @Nullable String lastReviewedTs,
        List<Long> participantAccountIds) {
    public ThreadCandidate {
        participantAccountIds = List.copyOf(participantAccountIds);
    }
}
