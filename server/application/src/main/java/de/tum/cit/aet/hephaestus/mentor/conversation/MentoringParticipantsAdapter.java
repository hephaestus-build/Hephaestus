package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.MentoringParticipants;
import de.tum.cit.aet.hephaestus.reviews.spi.MentoringRunDTO;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    @Transactional(readOnly = true)
    public Page<MentoringRunDTO> mentoringRuns(
            long workspaceId,
            Instant start,
            Instant end,
            MentoringRunDTO.@Nullable Source source,
            MentoringRunDTO.@Nullable Status status,
            Pageable page) {
        return runs.mentoringRuns(
                        workspaceId,
                        start,
                        end,
                        source == null ? "ALL" : source.name(),
                        status == null ? "ALL" : status.name(),
                        page)
                .map(row -> new MentoringRunDTO(
                        row.getId(),
                        row.getReviewId(),
                        MentoringRunDTO.Source.valueOf(row.getSource()),
                        MentoringRunDTO.Status.valueOf(row.getStatus()),
                        row.getCreatedAt(),
                        row.getStartedAt(),
                        row.getEndedAt(),
                        row.getParticipant(),
                        row.getModels(),
                        row.getCost()));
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
