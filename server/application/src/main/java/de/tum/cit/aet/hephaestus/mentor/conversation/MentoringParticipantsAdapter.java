package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.MentoringParticipants;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentoringParticipantsAdapter implements MentoringParticipants {
    private final MentoringActivityRepository runs;

    @Override
    public long knownParticipants(long workspaceId, Instant start, Instant end) {
        return runs.knownParticipants(workspaceId, start, end);
    }

    @Override
    public List<Active> activeMentoring(long workspaceId) {
        return runs.activeMentoring(workspaceId).stream()
                .map(row -> new Active(
                        row.getOperation(),
                        row.getState(),
                        row.getSince(),
                        row.getHold(),
                        row.getAttempt(),
                        row.getModels(),
                        row.getTokens(),
                        row.getParticipant(),
                        row.getCost()))
                .toList();
    }
}
