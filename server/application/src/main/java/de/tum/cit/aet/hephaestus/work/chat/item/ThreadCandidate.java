package de.tum.cit.aet.hephaestus.work.chat.item;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record ThreadCandidate(
        long workspaceId,
        long threadId,
        @Nullable Long connectionId,
        String teamId,
        String channelId,
        @Nullable String channelName,
        String threadTs,
        String lastTs,
        @Nullable String lastReviewedTs,
        List<Long> participantAccountIds) {
    public ThreadCandidate {
        participantAccountIds = List.copyOf(participantAccountIds);
    }
}
